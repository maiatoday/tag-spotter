package net.maiatoday.tagspotter.feature.tagalong

import com.google.adk.kt.models.LlmRequest
import com.google.adk.kt.models.LlmResponse
import com.google.adk.kt.models.Model
import com.google.adk.kt.runners.Runner
import com.google.adk.kt.sessions.SessionKey
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.FunctionCall
import com.google.adk.kt.types.Part
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.maiatoday.tagspotter.core.a2ui.A2UIAction
import net.maiatoday.tagspotter.core.a2ui.A2UIEngineType
import net.maiatoday.tagspotter.core.a2ui.A2UIRendererEngine
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import net.maiatoday.tagspotter.core.agent.StreetArtTools
import net.maiatoday.tagspotter.core.agent.ChatTitleFormatter
import net.maiatoday.tagspotter.core.agent.ChatTitleGenerator
import net.maiatoday.tagspotter.core.agent.TagAlongAgentFactory
import net.maiatoday.tagspotter.core.database.ChatMessage
import net.maiatoday.tagspotter.core.database.ChatSession
import net.maiatoday.tagspotter.core.database.FakeChatRepository
import net.maiatoday.tagspotter.core.database.FakeSpotRepository
import net.maiatoday.tagspotter.core.location.LocationData
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.model.SharedPack
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotOrigin
import net.maiatoday.tagspotter.core.photo.FakePhotoProcessor
import net.maiatoday.tagspotter.core.photo.PhotoMetadata
import net.maiatoday.tagspotter.core.sync.HybridSpotRepository
import net.maiatoday.tagspotter.core.sync.SyncManager
import net.maiatoday.tagspotter.feature.tagalong.fixtures.TagAlongMockFixtures
import net.maiatoday.tagspotter.feature.tagalong.ui.TagAlongNavEvent
import net.maiatoday.tagspotter.feature.tagalong.ui.TagAlongRunnerProvider
import net.maiatoday.tagspotter.feature.tagalong.ui.TagAlongSender
import net.maiatoday.tagspotter.feature.tagalong.ui.TagAlongViewModel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TagAlongViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeLlmModel(
        private val responseText: String,
        private val shouldThrow: Boolean = false
    ) : Model {
        override val name: String = "fake-test-model"

        override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
            if (shouldThrow) {
                throw RuntimeException("Simulated connection timeout")
            }
            emit(
                LlmResponse(
                    content = Content(
                        role = "model",
                        parts = listOf(Part(text = responseText))
                    )
                )
            )
        }
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialWelcomeMessageInsertedWhenSessionEmpty() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "empty-session"
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("empty-session", state.sessionId)
        assertEquals(1, state.messages.size)
        assertEquals(TagAlongSender.AGENT, state.messages.first().sender)
        assertTrue(state.messages.first().text!!.contains("TagAlong"))

        val dbMessages = chatRepo.getMessagesListForSession("empty-session")
        assertEquals(1, dbMessages.size)
        assertEquals("agent", dbMessages.first().sender)
    }

    @Test
    fun testLoadsExistingMessagesFromSession() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "existing-session",
                title = "Historical Art Chat",
                createdAt = 1000L,
                lastActiveAt = 2000L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "existing-session",
                sender = "user",
                text = "Where is the Cosmic Chameleon?",
                timestamp = 1001L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "existing-session",
                sender = "agent",
                text = "It is at Teufelsberg!",
                timestamp = 1002L
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "existing-session"
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.messages.size)
        assertEquals(TagAlongSender.USER, state.messages[0].sender)
        assertEquals("Where is the Cosmic Chameleon?", state.messages[0].text)
        assertEquals(TagAlongSender.AGENT, state.messages[1].sender)
        assertEquals("It is at Teufelsberg!", state.messages[1].text)
    }

    @Test
    fun testOfflineFallbackWhenRunnerIsNull() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "offline-session"
        )
        advanceUntilIdle()

        viewModel.sendMessage("Can you find me murals in Mitte?")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isOffline)
        assertNotNull(state.offlineMessage)

        // Initial welcome + User msg + Offline agent reply = 3 messages
        assertEquals(3, state.messages.size)
        val userMsg = state.messages[1]
        assertEquals(TagAlongSender.USER, userMsg.sender)
        assertEquals("Can you find me murals in Mitte?", userMsg.text)

        val offlineReply = state.messages[2]
        assertEquals(TagAlongSender.AGENT, offlineReply.sender)
        assertTrue(offlineReply.text!!.contains("offline mode"))

        // Check persisted messages in DB
        val dbMessages = chatRepo.getMessagesListForSession("offline-session")
        assertEquals(3, dbMessages.size)
    }

    @Test
    fun testAgentStreamingAndMapSyncWithSpotCard() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val response = """
            Here is a stunning mural in Kreuzberg:
            ```json
            ${TagAlongMockFixtures.SPOT_DOSSIER_JSON}
            ```
        """.trimIndent()

        val model = FakeLlmModel(response)
        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(model))

        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "spot-session"
        )
        advanceUntilIdle()

        viewModel.sendMessage("Find murals nearby")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isGenerating)
        assertFalse(state.isOffline)

        val agentMsg = state.messages.last()
        assertEquals(TagAlongSender.AGENT, agentMsg.sender)
        assertTrue(agentMsg.text!!.contains("Here is a stunning mural in Kreuzberg:"))
        assertNotNull(agentMsg.a2uiPayload)
        assertTrue(agentMsg.a2uiPayload!!.contains("Cosmic Chameleon"))

        // Verify Map Sync
        assertEquals(52.4972, state.mapCenterLat, 0.0001)
        assertEquals(13.2415, state.mapCenterLng, 0.0001)
        assertEquals("Cosmic Chameleon", state.focusedTitle)
        assertTrue(state.mapMarkers.any { it.title == "Cosmic Chameleon" })

        // Check persisted messages in DB
        val dbMessages = chatRepo.getMessagesListForSession("spot-session")
        val dbAgentMsg = dbMessages.last()
        assertEquals("agent", dbAgentMsg.sender)
        assertNotNull(dbAgentMsg.a2uiPayloadJson)
    }

    @Test
    fun testTourGenerationAndMapSyncWithWaypoints() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val response = """
            I planned a walking tour for you:
            ```json
            ${TagAlongMockFixtures.TOUR_SAMPLE_JSON}
            ```
        """.trimIndent()

        val model = FakeLlmModel(response)
        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(model))

        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "tour-session"
        )
        advanceUntilIdle()

        viewModel.sendMessage("Plan an alleyways tour")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isGenerating)

        // Tour card has 4 waypoints. First waypoint is at 52.5251, 13.4021
        assertEquals(52.5251, state.mapCenterLat, 0.0001)
        assertEquals(13.4021, state.mapCenterLng, 0.0001)
        assertTrue(state.focusedTitle.contains("The Cyber Samurai"))

        // Waypoints must be present in map markers
        assertTrue(state.mapMarkers.any { it.title == "The Cyber Samurai" })
        assertTrue(state.mapMarkers.any { it.title == "Neon Falcon" })
        assertTrue(state.mapMarkers.any { it.title == "Quantum Drip Wall" })
        assertTrue(state.mapMarkers.any { it.title == "Analog Dreamscape" })
    }

    @Test
    fun testSelectMockFixtureSyncsMapAndPersists() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "fixture-session"
        )
        advanceUntilIdle()

        viewModel.selectMockFixture("Walking Tour", TagAlongMockFixtures.TOUR_SAMPLE_JSON)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val lastMsg = state.messages.last()
        assertEquals(TagAlongSender.AGENT, lastMsg.sender)
        assertTrue(lastMsg.text!!.contains("Walking Tour"))
        assertEquals(TagAlongMockFixtures.TOUR_SAMPLE_JSON, lastMsg.a2uiPayload)

        // Verify map coordinates updated from the tour fixture
        assertEquals(52.5251, state.mapCenterLat, 0.0001)
        assertEquals(13.4021, state.mapCenterLng, 0.0001)

        val dbMessages = chatRepo.getMessagesListForSession("fixture-session")
        assertEquals(2, dbMessages.size)
        assertEquals(TagAlongMockFixtures.TOUR_SAMPLE_JSON, dbMessages.last().a2uiPayloadJson)
    }

    @Test
    fun testA2UIActionsHandledProperly() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "actions-session"
        )
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.hasExplicitMapFocus)

        // 1. ViewOnMap action
        viewModel.handleAction(
            A2UIAction.ViewOnMap(
                latitude = 52.5300,
                longitude = 13.4100,
                title = "Rosenthaler Mural"
            )
        )
        assertTrue(viewModel.uiState.value.hasExplicitMapFocus)
        assertEquals(52.5300, viewModel.uiState.value.mapCenterLat)
        assertEquals(13.4100, viewModel.uiState.value.mapCenterLng)
        assertEquals("Rosenthaler Mural", viewModel.uiState.value.focusedTitle)
        assertTrue(viewModel.uiState.value.mapMarkers.any { it.title == "Rosenthaler Mural" })

        // 2. NavigateToStop action
        viewModel.handleAction(
            A2UIAction.NavigateToStop(
                stopIndex = 3,
                latitude = 52.5350,
                longitude = 13.4150,
                title = "Urban Spree"
            )
        )
        assertEquals(52.5350, viewModel.uiState.value.mapCenterLat)
        assertEquals("Stop #3: Urban Spree", viewModel.uiState.value.focusedTitle)

        // 3. StarSpot action
        val initialStarred = viewModel.uiState.value.mapMarkers.first { it.title.contains("Rosenthaler Mural") }.isStarred
        viewModel.handleAction(A2UIAction.StarSpot("Rosenthaler Mural"))
        val toggledStarred = viewModel.uiState.value.mapMarkers.first { it.title.contains("Rosenthaler Mural") }.isStarred
        assertEquals(!initialStarred, toggledStarred)

        // 4. AnswerQuiz action
        val countBeforeQuiz = viewModel.uiState.value.messages.size
        viewModel.handleAction(
            A2UIAction.AnswerQuiz(
                quizId = "quiz-1",
                optionId = "opt-1",
                isCorrect = true
            )
        )
        advanceUntilIdle()
        assertEquals(countBeforeQuiz + 1, viewModel.uiState.value.messages.size)
        assertTrue(viewModel.uiState.value.messages.last().text!!.contains("Spot on!"))
    }

    @Test
    fun testRunnerExceptionSetsOfflineFallback() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val failingModel = FakeLlmModel(responseText = "", shouldThrow = true)
        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(failingModel))

        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "failing-session"
        )
        advanceUntilIdle()

        viewModel.sendMessage("Will this fail?")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isGenerating)
        assertTrue(state.isOffline)
        assertNotNull(state.offlineMessage)
        assertTrue(state.offlineMessage!!.contains("Simulated connection timeout"))

        val lastMsg = state.messages.last()
        assertTrue(lastMsg.text!!.contains("Unable to reach TagAlong agent"))

        val dbMessages = chatRepo.getMessagesListForSession("failing-session")
        assertTrue(dbMessages.last().text.contains("Unable to reach TagAlong agent"))
    }

    @Test
    fun testStartNewConversation() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        var clearSurfacesCalled = false
        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = flowOf()
            override fun getCatalogSchemaJson(): String = "{}"
            override fun processProtocolMessage(json: String): List<String> = emptyList()
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {}
            override fun clearSurfaces() {
                clearSurfacesCalled = true
            }
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(
                payloadJson: String,
                onAction: (A2UIAction) -> Unit,
                modifier: Modifier
            ) {}
        }
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "session-1"
        )
        advanceUntilIdle()
        assertEquals("session-1", viewModel.activeSessionId)

        viewModel.startNewConversation(fakeEngine)
        advanceUntilIdle()

        assertTrue(clearSurfacesCalled)
        val newSessionId = viewModel.activeSessionId
        assertTrue(newSessionId != "session-1")
        assertTrue(newSessionId.startsWith("session-"))

        val sessionInRepo = chatRepo.getSessionById(newSessionId)
        assertNotNull(sessionInRepo)

        val messagesInRepo = chatRepo.getMessagesListForSession(newSessionId)
        assertEquals(1, messagesInRepo.size)
        assertTrue(messagesInRepo.first().text.contains("TagAlong"))

        val uiState = viewModel.uiState.value
        assertEquals(newSessionId, uiState.sessionId)
        assertEquals(1, uiState.messages.size)
    }

    @Test
    fun testAttachEngineAndSelectMockFixturePopulatesSurfaceIds() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        var runRenderLoopCalled = false
        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = flowOf()
            override fun getCatalogSchemaJson(): String = "{}"
            override suspend fun runRenderLoop() {
                runRenderLoopCalled = true
            }
            override fun processProtocolMessage(json: String): List<String> = listOf("surface-fixture-1")
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {}
            override fun clearSurfaces() {}
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(
                payloadJson: String,
                onAction: (A2UIAction) -> Unit,
                modifier: Modifier
            ) {}
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "fixture-session"
        )
        advanceUntilIdle()

        viewModel.attachEngine(fakeEngine)
        advanceUntilIdle()
        assertTrue(runRenderLoopCalled)

        viewModel.selectMockFixture("SpotCard", TagAlongMockFixtures.SPOT_DOSSIER_JSON)
        advanceUntilIdle()

        val messages = viewModel.uiState.value.messages
        val fixtureMessage = messages.last()
        assertEquals(listOf("surface-fixture-1"), fixtureMessage.surfaceIds)
    }

    private class FakeTestSyncManager(
        private val publicSpots: List<SpotDetails> = emptyList()
    ) : SyncManager {
        override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
        override suspend fun syncNow() {}
        override fun startRealtimeSync(userId: String) {}
        override fun stopRealtimeSync() {}
        override suspend fun deleteSpot(uuid: String) {}
        override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
        override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
        override suspend fun saveImportedPack(sharedPack: SharedPack) {}
        override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> = publicSpots
    }

    @Test
    fun testSaveSpotClientEventSavesToRepositoryAndUpdatesDataModel() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val localSpotRepo = FakeSpotRepository()
        val syncManager = FakeTestSyncManager()
        val hybridRepo = HybridSpotRepository(localSpotRepo, syncManager)

        val updatedPaths = mutableListOf<Pair<String, Any?>>()
        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = flowOf()
            override fun getCatalogSchemaJson(): String = "{}"
            override fun processProtocolMessage(json: String): List<String> = emptyList()
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {
                updatedPaths.add(path to value)
            }
            override fun clearSurfaces() {}
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(
                payloadJson: String,
                onAction: (A2UIAction) -> Unit,
                modifier: Modifier
            ) {}
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "save-spot-session"
        )
        advanceUntilIdle()

        viewModel.attachEngine(fakeEngine)
        advanceUntilIdle()

        val saveAction = A2UIAction.ClientEvent(
            surfaceId = "surface-spot-1",
            name = "save_spot",
            context = mapOf(
                "spotId" to "spot-uuid-123",
                "title" to "Awesome Mural",
                "artist" to "Banksy",
                "category" to "mural",
                "latitude" to "52.52",
                "longitude" to "13.40",
                "imageUrl" to "https://example.com/mural.jpg"
            )
        )

        viewModel.handleAction(saveAction)
        advanceUntilIdle()

        val savedSpots = localSpotRepo.getAllSpots().first()
        assertEquals(1, savedSpots.size)
        val saved = savedSpots.first()
        assertEquals("spot-uuid-123", saved.spot.uuid)
        assertEquals("Awesome Mural", saved.spot.description)
        assertEquals(listOf("Banksy"), saved.spot.artists)
        assertEquals("graffiti", saved.spot.category) // mapped from mural to graffiti
        assertEquals(52.52, saved.spot.latitude)
        assertEquals(13.40, saved.spot.longitude)

        assertTrue(updatedPaths.contains("/spot/isSaved" to true))
    }

    @Test
    fun testToggleStarClientEventTogglesInRepositoryAndUpdatesDataModel() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val localSpotRepo = FakeSpotRepository()
        val syncManager = FakeTestSyncManager()
        val hybridRepo = HybridSpotRepository(localSpotRepo, syncManager)

        localSpotRepo.saveSpot(
            spot = Spot(
                id = 1L,
                uuid = "star-uuid-456",
                description = "Starry Spot",
                category = "graffiti",
                latitude = 10.0,
                longitude = 20.0,
                createdAt = 1000L,
                tags = listOf("graffiti"),
                status = "active",
                isStarred = false
            ),
            imagePath = "",
            thumbnailPath = ""
        )

        val updatedPaths = mutableListOf<Pair<String, Any?>>()
        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = flowOf()
            override fun getCatalogSchemaJson(): String = "{}"
            override fun processProtocolMessage(json: String): List<String> = emptyList()
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {
                updatedPaths.add(path to value)
            }
            override fun clearSurfaces() {}
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(
                payloadJson: String,
                onAction: (A2UIAction) -> Unit,
                modifier: Modifier
            ) {}
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "toggle-star-session"
        )
        advanceUntilIdle()

        viewModel.attachEngine(fakeEngine)
        advanceUntilIdle()

        val toggleAction = A2UIAction.ClientEvent(
            surfaceId = "surface-star-1",
            name = "toggle_star",
            context = mapOf("spotId" to "star-uuid-456")
        )

        viewModel.handleAction(toggleAction)
        advanceUntilIdle()

        val spotAfter = localSpotRepo.getAllSpots().first().find { it.spot.uuid == "star-uuid-456" }
        assertNotNull(spotAfter)
        assertTrue(spotAfter.spot.isStarred)
        assertTrue(updatedPaths.contains("/spot/isStarred" to true))

        viewModel.handleAction(toggleAction)
        advanceUntilIdle()

        val spotAfterSecond = localSpotRepo.getAllSpots().first().find { it.spot.uuid == "star-uuid-456" }
        assertNotNull(spotAfterSecond)
        assertFalse(spotAfterSecond.spot.isStarred)
        assertTrue(updatedPaths.contains("/spot/isStarred" to false))
    }

    @Test
    fun testOnPhotoAttachedExtractsMetadataAndMovesMapCenter() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val fakePhotoProcessor = FakePhotoProcessor().apply {
            metadataResult = PhotoMetadata(latitude = 48.8566, longitude = 2.3522, timestamp = 1700000000L)
            createThumbUriResult = "thumb_paris_path"
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            photoProcessor = fakePhotoProcessor,
            initialSessionId = "photo-session"
        )
        advanceUntilIdle()

        viewModel.onPhotoAttached("content://media/external/images/media/42")
        advanceUntilIdle()

        assertEquals("content://media/external/images/media/42", fakePhotoProcessor.extractMetadataFromUriCalledWith)
        assertEquals("content://media/external/images/media/42", fakePhotoProcessor.createThumbnailFromUriCalledWith)

        val state = viewModel.uiState.value
        assertEquals("content://media/external/images/media/42", state.attachedPhotoUri)
        assertEquals(48.8566, state.mapCenterLat)
        assertEquals(2.3522, state.mapCenterLng)
    }

    @Test
    fun testAllSessionsFlowEmission() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-1",
                title = "Kreuzberg Murals",
                createdAt = 1000L,
                lastActiveAt = 2000L
            )
        )
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-2",
                title = "Mitte Tour",
                createdAt = 1500L,
                lastActiveAt = 3000L
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "session-1"
        )
        advanceUntilIdle()

        val initialSessions = viewModel.allSessions.value
        assertEquals(2, initialSessions.size)
        assertTrue(initialSessions.any { it.sessionId == "session-1" })
        assertTrue(initialSessions.any { it.sessionId == "session-2" })

        // Add a 3rd session
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-3",
                title = "Friedrichshain Tags",
                createdAt = 2000L,
                lastActiveAt = 4000L
            )
        )
        advanceUntilIdle()

        val updatedSessions = viewModel.allSessions.value
        assertEquals(3, updatedSessions.size)
        assertTrue(updatedSessions.any { it.sessionId == "session-3" })
    }

    @Test
    fun testSwitchSessionClearsSurfacesAndReplaysA2UIPayload() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-A",
                title = "Session A",
                createdAt = 1000L
            )
        )
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-B",
                title = "Session B",
                createdAt = 2000L
            )
        )

        val payloadJson = TagAlongMockFixtures.SPOT_DOSSIER_JSON
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-B",
                sender = "user",
                text = "Show me the mural",
                timestamp = 2001L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-B",
                sender = "agent",
                text = "Here is the spot card",
                a2uiPayloadJson = payloadJson,
                timestamp = 2002L
            )
        )

        var clearSurfacesCount = 0
        val processedPayloads = mutableListOf<String>()

        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = flowOf()
            override fun getCatalogSchemaJson(): String = "{}"
            override fun processProtocolMessage(json: String): List<String> {
                processedPayloads.add(json)
                return listOf("surface-reconstructed-1")
            }
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {}
            override fun clearSurfaces() {
                clearSurfacesCount++
            }
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(
                payloadJson: String,
                onAction: (A2UIAction) -> Unit,
                modifier: Modifier
            ) {}
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "session-A"
        )
        advanceUntilIdle()

        viewModel.attachEngine(fakeEngine)
        advanceUntilIdle()

        val clearCountBefore = clearSurfacesCount

        viewModel.switchSession("session-B")
        advanceUntilIdle()

        assertTrue(clearSurfacesCount > clearCountBefore, "Expected clearSurfaces to be called on switchSession")
        assertEquals(1, processedPayloads.size)
        assertEquals(payloadJson, processedPayloads.first())

        val state = viewModel.uiState.value
        assertEquals("session-B", state.sessionId)
        assertEquals(2, state.messages.size)

        val agentMsg = state.messages[1]
        assertEquals(TagAlongSender.AGENT, agentMsg.sender)
        assertEquals("Here is the spot card", agentMsg.text)
        assertEquals(payloadJson, agentMsg.a2uiPayload)
        assertEquals(listOf("surface-reconstructed-1"), agentMsg.surfaceIds)
    }

    @Test
    fun testDeleteActiveSessionSwitchesToNextSessionWhenSessionsRemain() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-active",
                title = "Active Session",
                createdAt = 1000L,
                lastActiveAt = 1000L
            )
        )
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-next",
                title = "Next Session",
                createdAt = 2000L,
                lastActiveAt = 2000L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-next",
                sender = "agent",
                text = "Hello from session next",
                timestamp = 2001L
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "session-active"
        )
        advanceUntilIdle()

        assertEquals("session-active", viewModel.activeSessionId)

        viewModel.deleteSession("session-active")
        advanceUntilIdle()

        // Check chatRepo has deleted session-active
        val deletedSession = chatRepo.getSessionById("session-active")
        assertEquals(null, deletedSession)

        // Check activeSessionId switched to session-next
        assertEquals("session-next", viewModel.activeSessionId)
        val state = viewModel.uiState.value
        assertEquals("session-next", state.sessionId)
        assertEquals(1, state.messages.size)
        assertEquals("Hello from session next", state.messages.first().text)
    }

    @Test
    fun testDeleteActiveSessionStartsNewConversationWhenNoSessionsRemain() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "only-session",
                title = "Only Session",
                createdAt = 1000L,
                lastActiveAt = 1000L
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "only-session"
        )
        advanceUntilIdle()

        assertEquals("only-session", viewModel.activeSessionId)

        viewModel.deleteSession("only-session")
        advanceUntilIdle()

        // Verify old session deleted
        assertEquals(null, chatRepo.getSessionById("only-session"))

        // Verify switched to brand new session
        val state = viewModel.uiState.value
        assertTrue(state.sessionId != "only-session")
        assertTrue(state.sessionId.startsWith("session-"))
        assertEquals(1, state.messages.size)
        assertEquals(TagAlongSender.AGENT, state.messages.first().sender)
        assertTrue(state.messages.first().text!!.contains("TagAlong"))
    }

    @Test
    fun testDeleteNonActiveSessionLeavesActiveSessionUntouched() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "active-session",
                title = "Active Session",
                createdAt = 1000L,
                lastActiveAt = 2000L
            )
        )
        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "other-session",
                title = "Other Session",
                createdAt = 500L,
                lastActiveAt = 1000L
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "active-session"
        )
        advanceUntilIdle()

        assertEquals("active-session", viewModel.activeSessionId)

        viewModel.deleteSession("other-session")
        advanceUntilIdle()

        assertEquals(null, chatRepo.getSessionById("other-session"))
        assertEquals("active-session", viewModel.activeSessionId)
        assertEquals("active-session", viewModel.uiState.value.sessionId)
    }

    @Test
    fun testStreamingPartialsAndFinalAggregatedEventDoNotDuplicateProseOrSurface() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val fullResponse = """
            Check out Cosmic Chameleon!
            ```a2ui
            ${TagAlongMockFixtures.SPOT_DOSSIER_JSON}
            ```
        """.trimIndent()
        val splitIndex = fullResponse.length / 2
        val part1 = fullResponse.substring(0, splitIndex)
        val part2 = fullResponse.substring(splitIndex)

        val streamingModel = object : Model {
            override val name: String = "fake-streaming-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                emit(
                    LlmResponse(
                        content = Content(role = "model", parts = listOf(Part(text = part1))),
                        partial = true
                    )
                )
                emit(
                    LlmResponse(
                        content = Content(role = "model", parts = listOf(Part(text = part2))),
                        partial = true
                    )
                )
                // Final aggregated non-partial event repeating the full response
                emit(
                    LlmResponse(
                        content = Content(role = "model", parts = listOf(Part(text = fullResponse))),
                        partial = false
                    )
                )
            }
        }

        var processPayloadCalls = 0
        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = flowOf()
            override fun getCatalogSchemaJson(): String = "{}"
            override fun processProtocolMessage(json: String): List<String> {
                processPayloadCalls++
                return listOf("spot-surface-1")
            }
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {}
            override fun clearSurfaces() {}
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(payloadJson: String, onAction: (A2UIAction) -> Unit, modifier: Modifier) {}
        }

        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(streamingModel))
        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "streaming-session"
        )
        advanceUntilIdle()
        viewModel.attachEngine(fakeEngine)
        advanceUntilIdle()

        viewModel.sendMessage("Show me Teufelsberg")
        advanceUntilIdle()

        val agentMsg = viewModel.uiState.value.messages.last()
        assertEquals("Check out Cosmic Chameleon!", agentMsg.text)
        assertEquals(listOf("spot-surface-1"), agentMsg.surfaceIds)
        assertEquals(1, processPayloadCalls, "Identical A2UI surface should only be processed once")
    }

    @Test
    fun testIntermediateToolCallAndResponseEventsAreFiltered() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val localSpotRepo = FakeSpotRepository()
        val hybridRepo = HybridSpotRepository(localSpotRepo, FakeTestSyncManager())
        val tools = StreetArtTools(hybridRepo)

        var callCount = 0
        val toolCallingModel = object : Model {
            override val name: String = "fake-tool-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                callCount++
                if (callCount == 1) {
                    emit(
                        LlmResponse(
                            content = Content(
                                role = "model",
                                parts = listOf(
                                    Part(text = "INTERNAL_TOOL_PREAMBLE"),
                                    Part(
                                        functionCall = FunctionCall(
                                            id = "call-1",
                                            name = "getNearbySpots",
                                            args = mapOf("latitude" to 52.5, "longitude" to 13.4)
                                        )
                                    )
                                )
                            ),
                            partial = false
                        )
                    )
                } else {
                    emit(
                        LlmResponse(
                            content = Content(
                                role = "model",
                                parts = listOf(Part(text = "Here are the nearby murals I found!"))
                            ),
                            partial = false
                        )
                    )
                }
            }
        }

        val runner = TagAlongAgentFactory.createRunner(
            model = toolCallingModel,
            streetArtTools = tools
        )
        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "tool-filter-session"
        )
        advanceUntilIdle()

        viewModel.sendMessage("Any murals near 52.5, 13.4?")
        advanceUntilIdle()

        val agentMsg = viewModel.uiState.value.messages.last()
        assertEquals("Here are the nearby murals I found!", agentMsg.text)
        assertFalse(agentMsg.text!!.contains("INTERNAL_TOOL_PREAMBLE"))
        assertEquals(2, callCount, "Expected model to be invoked twice (tool call + final response)")
    }

    @Test
    fun testDynamicRunnerProviderTransitionsFromOfflineToLive() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        var currentRunner: Runner? = null

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "dynamic-runner-session",
            runnerProvider = TagAlongRunnerProvider { currentRunner }
        )
        advanceUntilIdle()

        // First send: no API key / runner yet -> offline fallback
        viewModel.sendMessage("Hello offline")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isOffline)
        assertTrue(viewModel.uiState.value.messages.last().text!!.contains("offline mode"))

        // Simulate user entering Gemini API key in Settings -> runnerProvider now returns live runner
        currentRunner = TagAlongAgentFactory.createRunner(
            TagAlongAgentFactory.createAgent(FakeLlmModel("Welcome back online!"))
        )

        viewModel.sendMessage("Hello online")
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isOffline)
        assertEquals("Welcome back online!", viewModel.uiState.value.messages.last().text)
    }

    @Test
    fun testOpenSpotDetailWithUuidResolvesToLocalRoomIdAndEmitsNavEvent() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val localSpotRepo = FakeSpotRepository()
        val hybridRepo = HybridSpotRepository(localSpotRepo, FakeTestSyncManager())

        val savedId = localSpotRepo.saveSpot(
            spot = Spot(
                id = 0L,
                uuid = "uuid-cosmic-chameleon",
                description = "Cosmic Chameleon",
                category = "graffiti",
                latitude = 52.4972,
                longitude = 13.2415,
                createdAt = 1000L,
                tags = listOf("mural"),
                status = "active"
            ),
            imagePath = "",
            thumbnailPath = ""
        )
        assertTrue(savedId > 0L)

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "nav-uuid-session"
        )
        advanceUntilIdle()

        val navEvents = mutableListOf<TagAlongNavEvent>()
        val collectJob = launch {
            viewModel.navigationEvents.collect { navEvents.add(it) }
        }
        advanceUntilIdle()

        // 1. A2UIAction.OpenSpotDetail with UUID string
        viewModel.handleAction(A2UIAction.OpenSpotDetail("uuid-cosmic-chameleon"))
        advanceUntilIdle()

        // 2. A2UIAction.ClientEvent("openSpotDetail") with UUID string
        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "openSpotDetail",
                surfaceId = "surface-1",
                context = mapOf("spotId" to "uuid-cosmic-chameleon")
            )
        )
        advanceUntilIdle()

        // 3. Direct numeric ID string
        viewModel.handleAction(A2UIAction.OpenSpotDetail("42"))
        advanceUntilIdle()

        assertEquals(
            listOf<TagAlongNavEvent>(
                TagAlongNavEvent.OpenSpotDetail(savedId),
                TagAlongNavEvent.OpenSpotDetail(savedId),
                TagAlongNavEvent.OpenSpotDetail(42L)
            ),
            navEvents
        )
        collectJob.cancel()
    }

    @Test
    fun testViewOnMapAndNavigateToStopEmitViewOnMainMapNavEvent() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val outbound = MutableSharedFlow<A2UIAction>(extraBufferCapacity = 8)
        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = outbound
            override fun getCatalogSchemaJson(): String = "{}"
            override fun processProtocolMessage(json: String): List<String> = emptyList()
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {}
            override fun clearSurfaces() {}
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(payloadJson: String, onAction: (A2UIAction) -> Unit, modifier: Modifier) {}
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "nav-map-session"
        )
        advanceUntilIdle()
        viewModel.attachEngine(fakeEngine)
        advanceUntilIdle()

        val navEvents = mutableListOf<TagAlongNavEvent>()
        val collectJob = launch {
            viewModel.navigationEvents.collect { navEvents.add(it) }
        }
        advanceUntilIdle()

        // Emit ViewOnMap through inline engine.outboundEvents
        outbound.emit(
            A2UIAction.ViewOnMap(
                latitude = 52.5251,
                longitude = 13.4021,
                title = "Cyber Samurai",
                spotId = "spot-cyber-1"
            )
        )
        advanceUntilIdle()

        assertEquals(52.5251, viewModel.uiState.value.mapCenterLat, 0.0001)
        assertEquals(13.4021, viewModel.uiState.value.mapCenterLng, 0.0001)
        assertEquals("Cyber Samurai", viewModel.uiState.value.focusedTitle)
        assertEquals("spot-cyber-1", viewModel.uiState.value.focusedMapTarget?.spotId)

        // Emit NavigateToStop directly
        viewModel.handleAction(
            A2UIAction.NavigateToStop(
                stopIndex = 2,
                latitude = 52.5015,
                longitude = 13.4190,
                title = "Astronaut Cosmonaut"
            )
        )
        advanceUntilIdle()

        assertEquals(2, navEvents.size)
        val firstEvent = navEvents[0] as TagAlongNavEvent.ViewOnMainMap
        assertEquals(52.5251, firstEvent.target.latitude, 0.0001)
        assertEquals(13.4021, firstEvent.target.longitude, 0.0001)
        assertEquals("Cyber Samurai", firstEvent.target.title)
        assertEquals("spot-cyber-1", firstEvent.target.spotId)

        val secondEvent = navEvents[1] as TagAlongNavEvent.ViewOnMainMap
        assertEquals(52.5015, secondEvent.target.latitude, 0.0001)
        assertEquals(13.4190, secondEvent.target.longitude, 0.0001)
        assertEquals("Stop #2: Astronaut Cosmonaut", secondEvent.target.title)
        assertTrue(secondEvent.target.requestId > firstEvent.target.requestId)
        collectJob.cancel()
    }

    @Test
    fun testOpenTourInGoogleMapsEmitsOpenExternalUrlNavEvent() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo
        )
        advanceUntilIdle()

        val navEvents = mutableListOf<TagAlongNavEvent>()
        val collectJob = launch {
            viewModel.navigationEvents.collect { navEvents.add(it) }
        }
        advanceUntilIdle()

        viewModel.handleAction(
            A2UIAction.OpenTourInGoogleMaps(
                tourTitle = "Berlin Street Art Walk",
                waypoints = listOf(
                    A2UIAction.TourRouteWaypoint(52.5251, 13.4021, "Cyber Samurai"),
                    A2UIAction.TourRouteWaypoint(52.5015, 13.4190, "Astronaut Cosmonaut")
                )
            )
        )
        advanceUntilIdle()

        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "openGoogleMapsRoute",
                surfaceId = "tour-1",
                context = mapOf(
                    "url" to "https://www.google.com/maps/dir/?api=1&destination=52.5,13.4&travelmode=walking"
                )
            )
        )
        advanceUntilIdle()

        // Non-Google-Maps URL should be ignored for safety
        viewModel.handleAction(
            A2UIAction.OpenTourInGoogleMaps(
                url = "https://evil.example.com/phish"
            )
        )
        advanceUntilIdle()

        assertEquals(2, navEvents.size)
        val fromWaypoints = navEvents[0] as TagAlongNavEvent.OpenExternalUrl
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=52.5015,13.419&waypoints=52.5251,13.4021&travelmode=walking",
            fromWaypoints.url
        )
        val fromExplicitUrl = navEvents[1] as TagAlongNavEvent.OpenExternalUrl
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=52.5,13.4&travelmode=walking",
            fromExplicitUrl.url
        )
        collectJob.cancel()
    }

    @Test
    fun testConversationalClientEventsForwardToRunnerAndProcessUpdateDataModel() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val capturedPrompts = mutableListOf<String>()
        val updateDataModelPayload = """
            [{"version":"v0.9","updateDataModel":{"surfaceId":"quiz-surface-1","path":"/result","value":"Correct!"}}]
        """.trimIndent()

        val capturingModel = object : Model {
            override val name: String = "capturing-event-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                val promptText = request.contents
                    .lastOrNull { it.role == "user" }
                    ?.parts?.mapNotNull { it.text }?.joinToString(" ") ?: ""
                capturedPrompts.add(promptText)
                emit(
                    LlmResponse(
                        content = Content(
                            role = "model",
                            parts = listOf(
                                Part(
                                    text = "Nice job!\n```a2ui\n$updateDataModelPayload\n```"
                                )
                            )
                        )
                    )
                )
            }
        }

        val processedPayloads = mutableListOf<String>()
        val fakeEngine = object : A2UIRendererEngine {
            override val engineType: A2UIEngineType = A2UIEngineType.A2UI_KMP_4K
            override val outboundEvents: Flow<A2UIAction> = flowOf()
            override fun getCatalogSchemaJson(): String = "{}"
            override fun processProtocolMessage(json: String): List<String> {
                processedPayloads.add(json)
                return listOf("quiz-surface-1")
            }
            override fun updateDataModel(surfaceId: String, path: String, value: Any?) {}
            override fun clearSurfaces() {}
            @Composable
            override fun RenderSurface(surfaceId: String, modifier: Modifier) {}
            @Composable
            override fun RenderSurface(payloadJson: String, onAction: (A2UIAction) -> Unit, modifier: Modifier) {}
        }

        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(capturingModel))
        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "client-event-session"
        )
        advanceUntilIdle()
        viewModel.attachEngine(fakeEngine)
        advanceUntilIdle()

        val initialUserCount = viewModel.uiState.value.messages.count { it.sender == TagAlongSender.USER }

        // 1. AnswerQuiz
        viewModel.handleAction(
            A2UIAction.AnswerQuiz(quizId = "quiz-1", optionId = "wildstyle", isCorrect = true)
        )
        advanceUntilIdle()

        // 2. Conversational ClientEvent (e.g., submit_quiz / save_draft_spot)
        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "save_draft_spot",
                surfaceId = "draft-surface-1",
                context = mapOf("title" to "Alley Dragon", "category" to "graffiti")
            )
        )
        advanceUntilIdle()

        // No raw JSON user bubbles should be added
        val finalUserCount = viewModel.uiState.value.messages.count { it.sender == TagAlongSender.USER }
        assertEquals(initialUserCount, finalUserCount, "Client events should not add raw JSON user chat bubbles")

        // Both events were forwarded to the ADK Runner
        assertEquals(2, capturedPrompts.size)
        assertTrue(capturedPrompts[0].contains("answer_quiz") && capturedPrompts[0].contains("wildstyle"))
        assertTrue(capturedPrompts[1].contains("save_draft_spot") && capturedPrompts[1].contains("Alley Dragon"))

        // Returned updateDataModel envelopes were processed by the engine
        assertEquals(2, processedPayloads.size)
        assertTrue(processedPayloads.all { it.contains("updateDataModel") })
        assertEquals("Nice job!", viewModel.uiState.value.messages.last().text)
    }

    @Test
    fun testSendMessageIncludesPhotoExifAndThumbnailContextWithoutShowingInUserBubble() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val fakePhotoProcessor = FakePhotoProcessor().apply {
            metadataResult = PhotoMetadata(latitude = 48.8566, longitude = 2.3522, timestamp = 1700000000L)
            createThumbUriResult = "/thumbs/paris_mural.jpg"
        }
        val fakeLocationProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData =
                LocationData(latitude = 52.5200, longitude = 13.4050, isFallback = false)
        }

        val capturedUserParts = mutableListOf<String>()
        val capturingModel = object : Model {
            override val name: String = "capturing-context-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                val text = request.contents
                    .lastOrNull { it.role == "user" }
                    ?.parts?.mapNotNull { it.text }?.joinToString("\n") ?: ""
                capturedUserParts.add(text)
                emit(
                    LlmResponse(
                        content = Content(role = "model", parts = listOf(Part(text = "Got it!")))
                    )
                )
            }
        }

        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(capturingModel))
        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            locationProvider = fakeLocationProvider,
            photoProcessor = fakePhotoProcessor,
            initialSessionId = "context-session"
        )
        advanceUntilIdle()

        // 1. Photo attached with EXIF GPS
        viewModel.sendMessage(text = "Identify this mural", photoUri = "content://media/mural/99")
        advanceUntilIdle()

        val photoUserBubble = viewModel.uiState.value.messages.first { it.sender == TagAlongSender.USER }
        assertEquals("Identify this mural", photoUserBubble.text)
        assertFalse(photoUserBubble.text!!.contains("[Context:"))

        assertTrue(capturedUserParts[0].contains("latitude=48.8566"))
        assertTrue(capturedUserParts[0].contains("longitude=2.3522"))
        assertTrue(capturedUserParts[0].contains("imagePath=content://media/mural/99"))
        assertTrue(capturedUserParts[0].contains("thumbnailPath=/thumbs/paris_mural.jpg"))

        // 2. No photo attached -> falls back to device GPS
        viewModel.sendMessage(text = "Find nearby murals")
        advanceUntilIdle()

        assertTrue(capturedUserParts[1].contains("latitude=52.52"))
        assertTrue(capturedUserParts[1].contains("longitude=13.405"))
    }

    @Test
    fun testSwitchSessionSeedsAdkRunnerWithPriorTurnsWithoutDuplicatingNewMessage() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(sessionId = "session-current", title = "Current", createdAt = 1000L)
        )
        chatRepo.createOrUpdateSession(
            ChatSession(sessionId = "session-history", title = "Kreuzberg History", createdAt = 2000L)
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-history",
                sender = "agent",
                text = "Hey! I'm **TagAlong**, your Street Art Companion. Ask me for nearby murals, generate a curated walking tour, test your graffiti style knowledge, or select a mock card below!",
                timestamp = 2000L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-history",
                sender = "user",
                text = "Who painted Astronaut Cosmonaut?",
                timestamp = 2001L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-history",
                sender = "agent",
                text = "Victor Ash painted Astronaut Cosmonaut in Kreuzberg.",
                timestamp = 2002L
            )
        )

        var capturedRequest: LlmRequest? = null
        val capturingModel = object : Model {
            override val name: String = "capturing-continuity-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                capturedRequest = request
                emit(
                    LlmResponse(
                        content = Content(
                            role = "model",
                            parts = listOf(Part(text = "He painted it in 2007 for the Backjumps festival."))
                        )
                    )
                )
            }
        }

        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(capturingModel))
        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "session-current"
        )
        advanceUntilIdle()

        viewModel.switchSession("session-history")
        advanceUntilIdle()

        // Session should already be created & seeded with the 2 non-welcome turns
        val sessionKey = SessionKey(runner.appName, TagAlongViewModel.ADK_USER_ID, "session-history")
        val seededSession = runner.sessionService.getSession(sessionKey)
        assertNotNull(seededSession)
        assertEquals(2, seededSession.events.size)

        // Send a follow-up question
        viewModel.sendMessage("What year was it painted?")
        advanceUntilIdle()

        val req = assertNotNull(capturedRequest)
        val turns = req.contents.map { content ->
            content.role to content.parts.mapNotNull { it.text }.joinToString(" ")
        }

        assertEquals(3, turns.size, "Expected 2 seeded turns + 1 new user turn, got: $turns")
        assertEquals("user" to "Who painted Astronaut Cosmonaut?", turns[0])
        assertEquals("model" to "Victor Ash painted Astronaut Cosmonaut in Kreuzberg.", turns[1])
        assertEquals("user" to "What year was it painted?", turns[2])
    }

    @Test
    fun testRestoredSessionSeedsLazilyProvidedRunnerBeforeRunAsync() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(sessionId = "session-restored", title = "Restored Chat", createdAt = 1000L)
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-restored",
                sender = "user",
                text = "Tell me about Teufelsberg.",
                timestamp = 1001L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-restored",
                sender = "agent",
                text = "Teufelsberg is a former listening station turned open-air street art gallery.",
                timestamp = 1002L
            )
        )

        var capturedRequest: LlmRequest? = null
        val capturingModel = object : Model {
            override val name: String = "lazy-runner-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                capturedRequest = request
                emit(
                    LlmResponse(
                        content = Content(
                            role = "model",
                            parts = listOf(Part(text = "Take the S-Bahn to Heerstraße."))
                        )
                    )
                )
            }
        }

        var lazyRunner: Runner? = null
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "session-restored",
            runnerProvider = TagAlongRunnerProvider { lazyRunner }
        )
        advanceUntilIdle()

        // Runner becomes available later (e.g., Desktop user enters API key in Settings)
        lazyRunner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(capturingModel))

        viewModel.sendMessage("How do I get there?")
        advanceUntilIdle()

        val req = assertNotNull(capturedRequest)
        val turns = req.contents.map { content ->
            content.role to content.parts.mapNotNull { it.text }.joinToString(" ")
        }
        assertEquals(3, turns.size, "Expected 2 restored turns + 1 new user turn without duplication, got: $turns")
        assertEquals("user" to "Tell me about Teufelsberg.", turns[0])
        assertEquals("model" to "Teufelsberg is a former listening station turned open-air street art gallery.", turns[1])
        assertEquals("user" to "How do I get there?", turns[2])
    }

    @Test
    fun testDeleteSessionRemovesSessionFromAdkRunnerSessionService() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(sessionId = "session-to-delete", title = "Delete Me", createdAt = 1000L)
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-to-delete",
                sender = "user",
                text = "Find murals in Mitte",
                timestamp = 1001L
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-to-delete",
                sender = "agent",
                text = "Found Cyber Samurai in Mitte.",
                timestamp = 1002L
            )
        )

        val runner = TagAlongAgentFactory.createRunner(
            TagAlongAgentFactory.createAgent(FakeLlmModel("Hello"))
        )
        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            initialSessionId = "session-to-delete"
        )
        advanceUntilIdle()

        val sessionKey = SessionKey(runner.appName, TagAlongViewModel.ADK_USER_ID, "session-to-delete")
        assertNotNull(
            runner.sessionService.getSession(sessionKey),
            "Expected restored session to exist in ADK sessionService before deletion"
        )

        viewModel.deleteSession("session-to-delete")
        advanceUntilIdle()

        assertNull(
            runner.sessionService.getSession(sessionKey),
            "Expected deleted session to be removed from ADK sessionService"
        )
        assertNull(chatRepo.getSessionById("session-to-delete"))
    }

    @Test
    fun testInitMapFromSourcesSkipsFallbackLocationAndAppliesFreshFix() = runTest(testDispatcher) {
        val fallbackProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData =
                LocationData(latitude = 40.7128, longitude = -74.0060, isFallback = true)
        }
        val fallbackVm = TagAlongViewModel(
            runner = null,
            chatRepository = FakeChatRepository(),
            locationProvider = fallbackProvider,
            initialSessionId = "fallback-loc-session"
        )
        advanceUntilIdle()

        assertFalse(fallbackVm.uiState.value.hasExplicitMapFocus)

        val freshProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData =
                LocationData(latitude = 48.8566, longitude = 2.3522, isFallback = false)
        }
        val freshVm = TagAlongViewModel(
            runner = null,
            chatRepository = FakeChatRepository(),
            locationProvider = freshProvider,
            initialSessionId = "fresh-loc-session"
        )
        advanceUntilIdle()

        assertTrue(freshVm.uiState.value.hasExplicitMapFocus)
        assertEquals(48.8566, freshVm.uiState.value.mapCenterLat, 0.0001)
        assertEquals(2.3522, freshVm.uiState.value.mapCenterLng, 0.0001)
    }

    @Test
    fun testInitialSessionLoadRestoresA2UIMapFocusAndMarkers() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        chatRepo.createOrUpdateSession(
            ChatSession(sessionId = "saved-map-session", title = "Saved Map", createdAt = 1000L)
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "saved-map-session",
                sender = "agent",
                text = "Here is Cosmic Chameleon",
                a2uiPayloadJson = TagAlongMockFixtures.SPOT_DOSSIER_JSON,
                timestamp = 1001L
            )
        )

        val freshProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData =
                LocationData(latitude = 48.8566, longitude = 2.3522, isFallback = false)
        }
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            locationProvider = freshProvider,
            initialSessionId = "saved-map-session"
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.hasExplicitMapFocus)
        assertEquals(52.4972, state.mapCenterLat, 0.0001)
        assertEquals(13.2415, state.mapCenterLng, 0.0001)
        assertEquals("Cosmic Chameleon", state.focusedTitle)
        assertTrue(state.mapMarkers.any { it.title == "Cosmic Chameleon" })
    }

    @Test
    fun testToggleRichUiDefaultsEnabledAndSelectsPlainTextRunnerWhenDisabled() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val richRunner = TagAlongAgentFactory.createRunner(
            TagAlongAgentFactory.createAgent(
                FakeLlmModel("Rich response\n```a2ui\n${TagAlongMockFixtures.SPOT_DOSSIER_JSON}\n```")
            )
        )
        val plainRunner = TagAlongAgentFactory.createRunner(
            TagAlongAgentFactory.createAgent(
                FakeLlmModel("Plain text mural list:\n- Cosmic Chameleon in Kreuzberg\n```a2ui\n${TagAlongMockFixtures.SPOT_DOSSIER_JSON}\n```"),
                enableRichUi = false
            )
        )

        var lastRequestedRichUi: Boolean? = null
        val dualProvider = object : TagAlongRunnerProvider {
            override fun getRunner(): Runner = richRunner
            override fun getRunner(richUiEnabled: Boolean): Runner {
                lastRequestedRichUi = richUiEnabled
                return if (richUiEnabled) richRunner else plainRunner
            }
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "rich-ui-toggle-session",
            runnerProvider = dualProvider
        )
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isRichUiEnabled)

        viewModel.toggleRichUi()
        assertFalse(viewModel.uiState.value.isRichUiEnabled)

        viewModel.sendMessage("Show murals nearby")
        advanceUntilIdle()

        assertEquals(false, lastRequestedRichUi)
        val agentMsg = viewModel.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }
        assertTrue(agentMsg.text?.contains("Plain text mural list") == true)
        assertNull(agentMsg.a2uiPayload, "Expected A2UI payload to be suppressed when Rich UI is disabled")
        assertTrue(agentMsg.surfaceIds.isEmpty(), "Expected no A2UI surfaces when Rich UI is disabled")

        viewModel.toggleRichUi()
        assertTrue(viewModel.uiState.value.isRichUiEnabled)

        viewModel.sendMessage("Show murals with cards")
        advanceUntilIdle()

        assertEquals(true, lastRequestedRichUi)
        val richMsg = viewModel.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }
        assertNotNull(richMsg.a2uiPayload, "Expected A2UI payload when Rich UI is re-enabled")
    }

    @Test
    fun testModeSwitchReseedsPreviousRunnerWithInterveningTurnsAndCleansUpBothOnDelete() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val richRequests = mutableListOf<LlmRequest>()
        val plainRequests = mutableListOf<LlmRequest>()

        val richModel = object : Model {
            override val name: String = "rich-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                richRequests.add(request)
                emit(
                    LlmResponse(
                        content = Content(
                            role = "model",
                            parts = listOf(Part(text = "Rich reply #${richRequests.size}"))
                        )
                    )
                )
            }
        }
        val plainModel = object : Model {
            override val name: String = "plain-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                plainRequests.add(request)
                emit(
                    LlmResponse(
                        content = Content(
                            role = "model",
                            parts = listOf(Part(text = "Plain reply #${plainRequests.size}"))
                        )
                    )
                )
            }
        }

        val richRunner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(richModel))
        val plainRunner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(plainModel, enableRichUi = false))
        val dualProvider = object : TagAlongRunnerProvider {
            override fun getRunner(): Runner = richRunner
            override fun getRunner(richUiEnabled: Boolean): Runner = if (richUiEnabled) richRunner else plainRunner
        }

        val sessionId = "mode-switch-reseed-session"
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = sessionId,
            runnerProvider = dualProvider
        )
        advanceUntilIdle()

        // Turn 1: Rich mode
        viewModel.sendMessage("Find murals in Kreuzberg")
        advanceUntilIdle()

        // Turn 2: Switch to Plain mode
        viewModel.toggleRichUi()
        viewModel.sendMessage("Give me the walking route in plain text")
        advanceUntilIdle()

        // Turn 3: Switch back to Rich mode -> richRunner must see Turn 2's user + model messages
        viewModel.toggleRichUi()
        viewModel.sendMessage("Now show stop 1 as a card")
        advanceUntilIdle()

        assertEquals(2, richRequests.size)
        val thirdTurnContents = richRequests.last().contents.map { content ->
            content.role to content.parts.mapNotNull { it.text }.joinToString(" ")
        }
        assertTrue(
            thirdTurnContents.any { (role, text) -> role == "user" && text.contains("walking route in plain text") },
            "Expected rich runner to receive intervening plain-mode user turn, got: $thirdTurnContents"
        )
        assertTrue(
            thirdTurnContents.any { (role, text) -> role == "model" && text.contains("Plain reply #1") },
            "Expected rich runner to receive intervening plain-mode model turn, got: $thirdTurnContents"
        )

        // Delete session -> both runners' in-memory sessions must be cleaned up
        viewModel.deleteSession(sessionId)
        advanceUntilIdle()

        assertNull(
            richRunner.sessionService.getSession(SessionKey(richRunner.appName, TagAlongViewModel.ADK_USER_ID, sessionId)),
            "Expected deleted session to be removed from rich runner"
        )
        assertNull(
            plainRunner.sessionService.getSession(SessionKey(plainRunner.appName, TagAlongViewModel.ADK_USER_ID, sessionId)),
            "Expected deleted session to be removed from plain runner"
        )
    }

    @Test
    fun testPlainTextModePreservesOrdinaryFencedJsonData() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val coordinatesReply = """
            Coordinates:
            ```json
            {"label": "surfaceId", "latitude": 52.4972, "longitude": 13.2415}
            ```
            ```a2ui
            ${TagAlongMockFixtures.SPOT_DOSSIER_JSON}
            ```
            ```a2ui
            ${TagAlongMockFixtures.SPOT_DOSSIER_JSON}
            ```
        """.trimIndent()
        val plainRunner = TagAlongAgentFactory.createRunner(
            TagAlongAgentFactory.createAgent(FakeLlmModel(coordinatesReply), enableRichUi = false)
        )
        val viewModel = TagAlongViewModel(
            runner = plainRunner,
            chatRepository = chatRepo,
            initialSessionId = "plain-json-preserve-session"
        )
        advanceUntilIdle()

        viewModel.setRichUiEnabled(false)
        viewModel.sendMessage("What are the coordinates?")
        advanceUntilIdle()

        val agentMsg = viewModel.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }
        val text = assertNotNull(agentMsg.text)
        assertTrue(
            text.contains("52.4972") && text.contains("13.2415"),
            "Expected ordinary fenced JSON coordinates (even with 'surfaceId' value) to be preserved, got: $text"
        )
        assertFalse(
            text.contains("createSurface"),
            "Expected all A2UI fences to be stripped in plain mode, got: $text"
        )
        assertNull(agentMsg.a2uiPayload)
        assertTrue(agentMsg.surfaceIds.isEmpty())
    }

    @Test
    fun testPlainTextModeErrorPathKeepsA2uiFiltered() = runTest(testDispatcher) {
        val failingModel = object : Model {
            override val name: String = "failing-plain-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                emit(
                    LlmResponse(
                        content = Content(
                            role = "model",
                            parts = listOf(
                                Part(
                                    text = "Partial reply\n```a2ui\n${TagAlongMockFixtures.SPOT_DOSSIER_JSON}\n```"
                                )
                            )
                        ),
                        partial = true
                    )
                )
                throw RuntimeException("stream interrupted")
            }
        }
        val plainRunner = TagAlongAgentFactory.createRunner(
            TagAlongAgentFactory.createAgent(failingModel, enableRichUi = false)
        )
        val viewModel = TagAlongViewModel(
            runner = plainRunner,
            chatRepository = FakeChatRepository(),
            initialSessionId = "plain-error-filter-session"
        )
        advanceUntilIdle()

        viewModel.setRichUiEnabled(false)
        viewModel.sendMessage("Show nearby art")
        advanceUntilIdle()

        val agentMsg = viewModel.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }
        val text = assertNotNull(agentMsg.text)
        assertTrue(text.contains("Partial reply"))
        assertTrue(text.contains("stream interrupted"))
        assertFalse(
            text.contains("createSurface"),
            "Expected error handler in plain mode not to restore raw A2UI fence, got: $text"
        )
    }

    @Test
    fun testPlainTextModeSuppressesUnfinishedA2uiFenceAndTrailingEnvelopeAfterMarkdownLink() = runTest(testDispatcher) {
        // 1. Trailing bare A2UI envelope after Markdown link [Map](...)
        val linkPlusEnvelope = """[Map](https://example.com) {"createSurface":{"surfaceId":"s1"}}"""
        val vm1 = TagAlongViewModel(
            runner = TagAlongAgentFactory.createRunner(
                TagAlongAgentFactory.createAgent(FakeLlmModel(linkPlusEnvelope), enableRichUi = false)
            ),
            chatRepository = FakeChatRepository(),
            initialSessionId = "plain-md-link-session"
        )
        advanceUntilIdle()
        vm1.setRichUiEnabled(false)
        vm1.sendMessage("Share the link")
        advanceUntilIdle()

        val msg1 = assertNotNull(vm1.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }.text)
        assertEquals("[Map](https://example.com)", msg1)

        // 2. Unfinished ```a2ui fence on stream failure
        val failingUnclosedModel = object : Model {
            override val name: String = "failing-unclosed-a2ui-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                emit(
                    LlmResponse(
                        content = Content(
                            role = "model",
                            parts = listOf(Part(text = "Partial prose\n```a2ui\n{\"createSurface\":{\"surfaceId\":\"s"))
                        ),
                        partial = true
                    )
                )
                throw RuntimeException("connection dropped")
            }
        }
        val vm2 = TagAlongViewModel(
            runner = TagAlongAgentFactory.createRunner(
                TagAlongAgentFactory.createAgent(failingUnclosedModel, enableRichUi = false)
            ),
            chatRepository = FakeChatRepository(),
            initialSessionId = "plain-unclosed-a2ui-session"
        )
        advanceUntilIdle()
        vm2.setRichUiEnabled(false)
        vm2.sendMessage("Show murals")
        advanceUntilIdle()

        val msg2 = assertNotNull(vm2.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }.text)
        assertTrue(msg2.contains("Partial prose"))
        assertTrue(msg2.contains("connection dropped"))
        assertFalse(msg2.contains("createSurface"), "Expected unclosed a2ui fence to be stripped, got: $msg2")

        // 3. Closed malformed ```a2ui block followed by prose preserves trailing prose
        val closedMalformedA2ui = "Intro\n```a2ui\n{\"createSurface\":\n```\nWalk north."
        val vm3 = TagAlongViewModel(
            runner = TagAlongAgentFactory.createRunner(
                TagAlongAgentFactory.createAgent(FakeLlmModel(closedMalformedA2ui), enableRichUi = false)
            ),
            chatRepository = FakeChatRepository(),
            initialSessionId = "plain-closed-malformed-a2ui-session"
        )
        advanceUntilIdle()
        vm3.setRichUiEnabled(false)
        vm3.sendMessage("Directions?")
        advanceUntilIdle()

        val msg3 = assertNotNull(vm3.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }.text)
        assertTrue(msg3.contains("Intro") && msg3.contains("Walk north."), "Expected prose after closed a2ui block to be preserved, got: $msg3")
        assertFalse(msg3.contains("createSurface"), "Expected closed malformed a2ui block to be removed, got: $msg3")

        // 4. Closed ```a2ui block containing inline triple backticks inside JSON string
        val inlineBackticksA2ui = "Intro\n```a2ui\n{\"updateDataModel\":{\"surfaceId\":\"s\",\"path\":\"/text\",\"value\":\"Use ``` here\"}}\n```\nWalk north."
        val vm4 = TagAlongViewModel(
            runner = TagAlongAgentFactory.createRunner(
                TagAlongAgentFactory.createAgent(FakeLlmModel(inlineBackticksA2ui), enableRichUi = false)
            ),
            chatRepository = FakeChatRepository(),
            initialSessionId = "plain-inline-backticks-a2ui-session"
        )
        advanceUntilIdle()
        vm4.setRichUiEnabled(false)
        vm4.sendMessage("Directions?")
        advanceUntilIdle()

        val msg4 = assertNotNull(vm4.uiState.value.messages.last { it.sender == TagAlongSender.AGENT }.text)
        assertTrue(msg4.contains("Intro") && msg4.contains("Walk north."), "Expected Intro and Walk north. preserved, got: $msg4")
        assertFalse(msg4.contains("updateDataModel") || msg4.contains("Use ``` here"), "Expected entire a2ui block with inline backticks to be removed, got: $msg4")
    }

    @Test
    fun testModeSwitchAcrossViewModelInstancesReseedsCachedRunner() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val richRequests = mutableListOf<LlmRequest>()
        val richModel = object : Model {
            override val name: String = "cached-rich-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                richRequests.add(request)
                emit(LlmResponse(content = Content(role = "model", parts = listOf(Part(text = "Rich reply")))))
            }
        }
        val plainModel = FakeLlmModel("Plain reply across VM")

        val cachedRichRunner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(richModel))
        val cachedPlainRunner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(plainModel, enableRichUi = false))
        val provider = object : TagAlongRunnerProvider {
            override fun getRunner(): Runner = cachedRichRunner
            override fun getRunner(richUiEnabled: Boolean): Runner = if (richUiEnabled) cachedRichRunner else cachedPlainRunner
        }

        val sessionId = "cross-vm-mode-switch-session"
        val vm1 = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = sessionId,
            runnerProvider = provider
        )
        advanceUntilIdle()
        vm1.sendMessage("First rich turn")
        advanceUntilIdle()
        vm1.setRichUiEnabled(false)
        vm1.sendMessage("Second plain turn")
        advanceUntilIdle()

        // New ViewModel instance reusing the same application-scoped cached runners
        val vm2 = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = sessionId,
            runnerProvider = provider
        )
        advanceUntilIdle()
        vm2.sendMessage("Third rich turn after VM recreation")
        advanceUntilIdle()

        val contents = richRequests.last().contents.map { c ->
            c.role to c.parts.mapNotNull { it.text }.joinToString(" ")
        }
        assertTrue(
            contents.any { (role, text) -> role == "user" && text.contains("Second plain turn") },
            "Expected recreated ViewModel to reseed cached rich runner with plain turn, got: $contents"
        )
        assertTrue(
            contents.any { (role, text) -> role == "model" && text.contains("Plain reply across VM") },
            "Expected recreated ViewModel to reseed cached rich runner with plain reply, got: $contents"
        )
    }

    @Test
    fun testFilterByStyleOfflineRendersMatchingSpotCards() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val spotRepo = FakeSpotRepository()
        spotRepo.saveSpot(
            spot = Spot(
                uuid = "spot-stencil-1",
                latitude = 52.52,
                longitude = 13.40,
                createdAt = 1_749_945_600_000L,
                description = "Midnight Stencil Fox",
                tags = listOf("stencil", "neon"),
                category = "graffiti",
                status = "active",
                artists = listOf("Inkie")
            ),
            imagePath = "/img/fox.jpg",
            thumbnailPath = "/img/fox-thumb.jpg"
        )
        val noOpSync = object : SyncManager {
            override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
            override suspend fun syncNow() {}
            override fun startRealtimeSync(userId: String) {}
            override fun stopRealtimeSync() {}
            override suspend fun deleteSpot(uuid: String) {}
            override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
            override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
            override suspend fun saveImportedPack(sharedPack: SharedPack) {}
            override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> = emptyList()
        }
        val hybridRepo = HybridSpotRepository(spotRepo, noOpSync)

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "filter-style-offline-session"
        )
        advanceUntilIdle()

        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "filter_by_style",
                surfaceId = "artist-bio-1",
                context = mapOf("style" to "stencil")
            )
        )
        advanceUntilIdle()

        val lastMsg = viewModel.uiState.value.messages.last()
        assertEquals(TagAlongSender.AGENT, lastMsg.sender)
        assertTrue(lastMsg.text!!.contains("stencil"))
        val payload = assertNotNull(lastMsg.a2uiPayload)
        assertTrue(payload.contains("\"SpotCard\""))
        assertTrue(payload.contains("spot-stencil-1"))
        assertTrue(payload.contains("Midnight Stencil Fox"))
    }

    @Test
    fun testFilterByStyleOfflineWithNoMatchesShowsHelpfulMessage() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = null,
            initialSessionId = "filter-style-empty-session"
        )
        advanceUntilIdle()

        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "filter_by_style",
                surfaceId = "artist-bio-1",
                context = mapOf("style" to "wildstyle")
            )
        )
        advanceUntilIdle()

        val lastMsg = viewModel.uiState.value.messages.last()
        assertEquals(TagAlongSender.AGENT, lastMsg.sender)
        assertTrue(lastMsg.text!!.contains("wildstyle"))
        assertNull(lastMsg.a2uiPayload)
    }

    @Test
    fun testFilterByStylePlainTextModeListsMatchingSpotsWithoutA2ui() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val spotRepo = FakeSpotRepository()
        spotRepo.saveSpot(
            spot = Spot(
                uuid = "spot-neon-1",
                latitude = 52.52,
                longitude = 13.40,
                createdAt = 1_749_945_600_000L,
                description = "Glowing Alley Owl",
                tags = listOf("neon"),
                category = "graffiti",
                status = "active",
                artists = listOf("Volt")
            ),
            imagePath = "",
            thumbnailPath = ""
        )
        val noOpSync = object : SyncManager {
            override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
            override suspend fun syncNow() {}
            override fun startRealtimeSync(userId: String) {}
            override fun stopRealtimeSync() {}
            override suspend fun deleteSpot(uuid: String) {}
            override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
            override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
            override suspend fun saveImportedPack(sharedPack: SharedPack) {}
            override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> = emptyList()
        }
        val hybridRepo = HybridSpotRepository(spotRepo, noOpSync)

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "filter-style-plain-session"
        )
        advanceUntilIdle()
        viewModel.setRichUiEnabled(false)

        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "filter_by_style",
                surfaceId = "artist-bio-1",
                context = mapOf("style" to "neon")
            )
        )
        advanceUntilIdle()

        val lastMsg = viewModel.uiState.value.messages.last()
        assertEquals(TagAlongSender.AGENT, lastMsg.sender)
        val text = assertNotNull(lastMsg.text)
        assertTrue(text.contains("Glowing Alley Owl"))
        assertTrue(text.contains("Volt"))
        assertNull(lastMsg.a2uiPayload)
    }

    @Test
    fun testFilterByStyleRemoteOnlySpotMarksIsSavedFalse() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val spotRepo = FakeSpotRepository()
        val remoteSpot = SpotDetails(
            spot = Spot(
                id = 0L,
                uuid = "remote-public-1",
                latitude = 52.53,
                longitude = 13.41,
                createdAt = 1_749_945_600_000L,
                description = "Public Rooftop Tag",
                tags = listOf("stencil"),
                category = "graffiti",
                status = "active",
                artists = listOf("PublicArtist"),
                isPublic = true
            ),
            images = emptyList(),
            notes = emptyList()
        )
        val syncWithRemote = object : SyncManager {
            override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
            override suspend fun syncNow() {}
            override fun startRealtimeSync(userId: String) {}
            override fun stopRealtimeSync() {}
            override suspend fun deleteSpot(uuid: String) {}
            override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
            override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
            override suspend fun saveImportedPack(sharedPack: SharedPack) {}
            override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> = listOf(remoteSpot)
        }
        val hybridRepo = HybridSpotRepository(spotRepo, syncWithRemote)

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "filter-style-remote-session"
        )
        advanceUntilIdle()

        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "filter_by_style",
                surfaceId = "artist-bio-1",
                context = mapOf("style" to "stencil")
            )
        )
        advanceUntilIdle()

        val payload = assertNotNull(viewModel.uiState.value.messages.last().a2uiPayload)
        assertTrue(payload.contains("remote-public-1"))
        assertTrue(payload.contains("\"isSaved\":false"), "Expected remote-only public spot to have isSaved=false, got: $payload")
    }

    @Test
    fun testFilterByStyleReseedsAdkSessionForFollowUpTurn() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val spotRepo = FakeSpotRepository()
        spotRepo.saveSpot(
            spot = Spot(
                uuid = "spot-stencil-followup",
                latitude = 52.52,
                longitude = 13.40,
                createdAt = 1_749_945_600_000L,
                description = "Midnight Stencil Fox",
                tags = listOf("stencil"),
                category = "graffiti",
                status = "active",
                artists = listOf("Inkie")
            ),
            imagePath = "",
            thumbnailPath = ""
        )
        val noOpSync = object : SyncManager {
            override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
            override suspend fun syncNow() {}
            override fun startRealtimeSync(userId: String) {}
            override fun stopRealtimeSync() {}
            override suspend fun deleteSpot(uuid: String) {}
            override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
            override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
            override suspend fun saveImportedPack(sharedPack: SharedPack) {}
            override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> = emptyList()
        }
        val hybridRepo = HybridSpotRepository(spotRepo, noOpSync)

        val requests = mutableListOf<LlmRequest>()
        val recordingModel = object : Model {
            override val name: String = "recording-filter-model"
            override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> = flow {
                requests.add(request)
                emit(LlmResponse(content = Content(role = "model", parts = listOf(Part(text = "Got it!")))))
            }
        }
        val runner = TagAlongAgentFactory.createRunner(TagAlongAgentFactory.createAgent(recordingModel))

        val viewModel = TagAlongViewModel(
            runner = runner,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "filter-style-reseed-session"
        )
        advanceUntilIdle()

        // First turn seeds the ADK session
        viewModel.sendMessage("Tell me about Inkie")
        advanceUntilIdle()

        // Local style filter runs without calling the model
        val countBeforeFilter = requests.size
        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "filter_by_style",
                surfaceId = "artist-bio-1",
                context = mapOf("style" to "stencil")
            )
        )
        advanceUntilIdle()
        assertEquals(countBeforeFilter, requests.size, "Matched local style filter should not call the model")

        // Follow-up turn should include the locally filtered spot in runner history
        viewModel.sendMessage("Tell me more about the first one")
        advanceUntilIdle()

        val lastRequestTexts = requests.last().contents.flatMap { c -> c.parts.mapNotNull { it.text } }
        assertTrue(
            lastRequestTexts.any { it.contains("Midnight Stencil Fox") },
            "Expected runner history to include locally filtered spot, got: $lastRequestTexts"
        )
    }

    @Test
    fun testFilterByStyleCapturesSessionIdAcrossSessionSwitch() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val spotRepo = FakeSpotRepository()
        spotRepo.saveSpot(
            spot = Spot(
                uuid = "spot-session-guard",
                latitude = 52.55,
                longitude = 13.45,
                createdAt = 1_749_945_600_000L,
                description = "Session Guard Mural",
                tags = listOf("stencil"),
                category = "graffiti",
                status = "active",
                artists = listOf("Inkie")
            ),
            imagePath = "",
            thumbnailPath = ""
        )
        val fetchGate = CompletableDeferred<Unit>()
        val gatedSync = object : SyncManager {
            override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
            override suspend fun syncNow() {}
            override fun startRealtimeSync(userId: String) {}
            override fun stopRealtimeSync() {}
            override suspend fun deleteSpot(uuid: String) {}
            override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
            override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
            override suspend fun saveImportedPack(sharedPack: SharedPack) {}
            override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> {
                fetchGate.await()
                return emptyList()
            }
        }
        val hybridRepo = HybridSpotRepository(spotRepo, gatedSync)

        chatRepo.createOrUpdateSession(
            ChatSession(sessionId = "session-b", title = "Other Session", createdAt = 2000L, lastActiveAt = 2000L)
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "session-a"
        )
        advanceUntilIdle()

        // Start filter in session-a (suspends on fetchGate)
        viewModel.handleAction(
            A2UIAction.ClientEvent(
                name = "filter_by_style",
                surfaceId = "artist-bio-1",
                context = mapOf("style" to "stencil")
            )
        )
        // Switch to session-b before fetch finishes
        viewModel.switchSession("session-b")
        advanceUntilIdle()

        // Unblock fetch
        fetchGate.complete(Unit)
        advanceUntilIdle()

        assertEquals("session-b", viewModel.uiState.value.sessionId)
        assertTrue(
            viewModel.uiState.value.messages.none { it.text?.contains("Session Guard Mural") == true },
            "Result from session-a must not leak into session-b UI"
        )
        val sessionAMessages = chatRepo.getMessagesListForSession("session-a")
        assertTrue(
            sessionAMessages.any { it.text.contains("Session Guard Mural") },
            "Result must still be persisted under captured session-a"
        )
        val sessionBMessages = chatRepo.getMessagesListForSession("session-b")
        assertTrue(
            sessionBMessages.none { it.text.contains("Session Guard Mural") },
            "Result must not be persisted under session-b"
        )
    }

    @Test
    fun testUpdateSpotAndAddNoteClientEventsRespectOwnership() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val localSpotRepo = FakeSpotRepository().apply { activeUid = "user-1" }
        val syncManager = FakeTestSyncManager()
        val hybridRepo = HybridSpotRepository(localSpotRepo, syncManager)

        localSpotRepo.saveSpot(
            spot = Spot(
                uuid = "owned-vm-spot",
                latitude = 52.5,
                longitude = 13.4,
                createdAt = 1000L,
                description = "Original Spot",
                tags = listOf("stencil"),
                category = "graffiti",
                status = "active",
                artists = listOf("Inkie"),
                ownerUid = "user-1",
                origin = SpotOrigin.OWN
            ),
            imagePath = "/photos/initial.jpg",
            thumbnailPath = "/thumbs/initial.jpg"
        )
        localSpotRepo.savePublicSpot(
            SpotDetails(
                spot = Spot(
                    uuid = "other-vm-spot",
                    latitude = 52.51,
                    longitude = 13.41,
                    createdAt = 1000L,
                    description = "Other User Public Spot",
                    tags = listOf("mural"),
                    category = "graffiti",
                    status = "active",
                    artists = listOf("Banksy"),
                    ownerUid = "user-2",
                    isPublic = true,
                    origin = SpotOrigin.PUBLIC_CACHE
                ),
                images = emptyList(),
                notes = emptyList()
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            hybridSpotRepository = hybridRepo,
            initialSessionId = "update-spot-session"
        )
        advanceUntilIdle()

        // Owner updates metadata + adds photo
        viewModel.handleAction(
            A2UIAction.ClientEvent(
                surfaceId = "surface-1",
                name = "update_spot",
                context = mapOf(
                    "spotUuid" to "owned-vm-spot",
                    "artist" to "Faith47",
                    "imagePath" to "/photos/matched.jpg"
                )
            )
        )
        // Owner adds a note
        viewModel.handleAction(
            A2UIAction.ClientEvent(
                surfaceId = "surface-1",
                name = "add_note",
                context = mapOf(
                    "spotUuid" to "owned-vm-spot",
                    "noteText" to "Painted in May 2025"
                )
            )
        )
        // Attempt to update another user's public spot
        viewModel.handleAction(
            A2UIAction.ClientEvent(
                surfaceId = "surface-2",
                name = "update_spot",
                context = mapOf(
                    "spotUuid" to "other-vm-spot",
                    "artist" to "Unauthorized"
                )
            )
        )
        advanceUntilIdle()

        val ownedAfter = localSpotRepo.getAllSpots().first().first { it.spot.uuid == "owned-vm-spot" }
        assertEquals(listOf("Inkie", "Faith47"), ownedAfter.spot.artists)
        assertEquals(2, ownedAfter.images.size)
        assertEquals("/photos/matched.jpg", ownedAfter.images.last().imagePath)
        assertEquals(1, ownedAfter.notes.size)
        assertEquals("Painted in May 2025", ownedAfter.notes.first().noteText)

        val otherAfter = localSpotRepo.getAllSpots().first().first { it.spot.uuid == "other-vm-spot" }
        assertEquals(listOf("Banksy"), otherAfter.spot.artists)
        assertTrue(
            viewModel.uiState.value.messages.any { it.text?.contains("only update spots that you own") == true }
        )
    }

    @Test
    fun testFirstUserTypedInteractionGeneratesAiTitleOnce() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val generatedInputs = mutableListOf<String>()
        val titleGenerator = ChatTitleGenerator { input ->
            generatedInputs.add(input)
            "Kreuzberg Mural Walk"
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "title-session-1",
            chatTitleGenerator = titleGenerator
        )
        advanceUntilIdle()

        assertEquals(ChatTitleFormatter.DEFAULT_CHAT_TITLE, chatRepo.getSessionById("title-session-1")?.title)

        // First typed message triggers title generation
        viewModel.sendMessage(text = "Can you show me murals in Kreuzberg?")
        advanceUntilIdle()

        assertEquals("Kreuzberg Mural Walk", chatRepo.getSessionById("title-session-1")?.title)
        assertEquals(listOf("Can you show me murals in Kreuzberg?"), generatedInputs)

        // Second typed message must NOT re-trigger title generation
        viewModel.sendMessage(text = "What about Friedrichshain?")
        advanceUntilIdle()

        assertEquals("Kreuzberg Mural Walk", chatRepo.getSessionById("title-session-1")?.title)
        assertEquals(1, generatedInputs.size)
    }

    @Test
    fun testPhotoOnlyFirstMessageWaitsForFirstUserTypedInteraction() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val generatedInputs = mutableListOf<String>()
        val titleGenerator = ChatTitleGenerator { input ->
            generatedInputs.add(input)
            "Neon Fox Mural ID"
        }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "photo-first-session",
            chatTitleGenerator = titleGenerator
        )
        advanceUntilIdle()

        // Photo-only message should NOT trigger naming
        viewModel.sendMessage(text = "", photoUri = "file:///tmp/fox.jpg")
        advanceUntilIdle()

        assertEquals(ChatTitleFormatter.DEFAULT_CHAT_TITLE, chatRepo.getSessionById("photo-first-session")?.title)
        assertTrue(generatedInputs.isEmpty())

        // First typed message triggers naming
        viewModel.sendMessage(text = "Who painted this neon fox mural?")
        advanceUntilIdle()

        assertEquals("Neon Fox Mural ID", chatRepo.getSessionById("photo-first-session")?.title)
        assertEquals(listOf("Who painted this neon fox mural?"), generatedInputs)
    }

    @Test
    fun testFallbackTitleUsedWhenOfflineOrTitleGeneratorFails() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val failingGenerator = ChatTitleGenerator { throw IllegalStateException("offline") }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "fallback-title-session",
            chatTitleGenerator = failingGenerator
        )
        advanceUntilIdle()

        viewModel.sendMessage(text = "Hey TagAlong, show me Banksy pieces in Bristol?")
        advanceUntilIdle()

        assertEquals("Banksy pieces in Bristol", chatRepo.getSessionById("fallback-title-session")?.title)
    }

    @Test
    fun testManualRenameUpdatesTitleAndPreventsInFlightAiOverwrite() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val gate = CompletableDeferred<String?>()
        val slowGenerator = ChatTitleGenerator { gate.await() }

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            initialSessionId = "manual-rename-session",
            chatTitleGenerator = slowGenerator
        )
        advanceUntilIdle()

        viewModel.sendMessage(text = "Find murals around East Side Gallery")
        runCurrent()

        // Fallback title applied immediately while AI is in flight
        assertEquals(
            "Find murals around East Side Gallery",
            chatRepo.getSessionById("manual-rename-session")?.title
        )

        // User manually renames the session before AI finishes
        viewModel.renameSession("manual-rename-session", "  Berlin Weekend Route  ")
        // Blank rename should be ignored
        viewModel.renameSession("manual-rename-session", "   ")
        advanceUntilIdle()

        assertEquals("Berlin Weekend Route", chatRepo.getSessionById("manual-rename-session")?.title)

        // Even if the slow AI call now completes, it must not overwrite the manual rename
        gate.complete("East Side Gallery Murals")
        advanceUntilIdle()

        assertEquals("Berlin Weekend Route", chatRepo.getSessionById("manual-rename-session")?.title)
    }

    @Test
    fun testStartupResumesMostRecentConversationWithinOneWeek() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val now = 2_000_000_000_000L
        val twoDaysAgo = now - (2L * 24L * 60L * 60L * 1000L)
        val fiveDaysAgo = now - (5L * 24L * 60L * 60L * 1000L)

        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "older-recent",
                title = "Kreuzberg Murals",
                createdAt = fiveDaysAgo,
                lastActiveAt = fiveDaysAgo
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "older-recent",
                sender = "user",
                text = "Show Kreuzberg murals",
                timestamp = fiveDaysAgo
            )
        )

        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "newest-recent",
                title = "Teufelsberg Tour",
                createdAt = twoDaysAgo,
                lastActiveAt = twoDaysAgo
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "newest-recent",
                sender = "user",
                text = "Plan a Teufelsberg tour",
                timestamp = twoDaysAgo
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            clock = { now }
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("newest-recent", state.sessionId)
        assertEquals(1, state.messages.size)
        assertEquals("Plan a Teufelsberg tour", state.messages.first().text)
    }

    @Test
    fun testStartupResumesConversationAtExactOneWeekBoundary() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val now = 2_000_000_000_000L
        val exactlyOneWeekAgo = now - TagAlongViewModel.RECENT_SESSION_MAX_AGE_MILLIS

        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "boundary-session",
                title = "Boundary Chat",
                createdAt = exactlyOneWeekAgo,
                lastActiveAt = exactlyOneWeekAgo
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "boundary-session",
                sender = "user",
                text = "Still within a week",
                timestamp = exactlyOneWeekAgo
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            clock = { now }
        )
        advanceUntilIdle()

        assertEquals("boundary-session", viewModel.uiState.value.sessionId)
        assertEquals("Still within a week", viewModel.uiState.value.messages.first().text)
    }

    @Test
    fun testStartupCreatesNewConversationWhenExistingSessionsAreOlderThanOneWeek() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val now = 2_000_000_000_000L
        val olderThanOneWeek = now - TagAlongViewModel.RECENT_SESSION_MAX_AGE_MILLIS - 1L

        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "stale-session",
                title = "Old Chat",
                createdAt = olderThanOneWeek,
                lastActiveAt = olderThanOneWeek
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "stale-session",
                sender = "user",
                text = "Old question",
                timestamp = olderThanOneWeek
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            clock = { now }
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("session-$now", state.sessionId)
        assertEquals(1, state.messages.size)
        assertEquals(TagAlongSender.AGENT, state.messages.first().sender)
        assertTrue(state.messages.first().text!!.contains("TagAlong"))
        assertEquals(2, chatRepo.getAllSessions().first().size)
    }

    @Test
    fun testStartupPrefersRecentConversationWithContentOverNewerWelcomeOnlySession() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val now = 2_000_000_000_000L
        val oneDayAgo = now - (1L * 24L * 60L * 60L * 1000L)
        val threeDaysAgo = now - (3L * 24L * 60L * 60L * 1000L)

        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "real-chat",
                title = "Street Art Walk",
                createdAt = threeDaysAgo,
                lastActiveAt = threeDaysAgo
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "real-chat",
                sender = "user",
                text = "Any murals near Warschauer Str?",
                timestamp = threeDaysAgo
            )
        )

        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = TagAlongViewModel.DEFAULT_SESSION_ID,
                title = ChatTitleFormatter.DEFAULT_CHAT_TITLE,
                createdAt = oneDayAgo,
                lastActiveAt = oneDayAgo
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = TagAlongViewModel.DEFAULT_SESSION_ID,
                sender = "agent",
                text = "Hey! I'm **TagAlong**, your Street Art Companion. Ask me about nearby murals, walking tours, or street art styles.",
                timestamp = oneDayAgo
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            clock = { now }
        )
        advanceUntilIdle()

        assertEquals("real-chat", viewModel.uiState.value.sessionId)
        assertEquals("Any murals near Warschauer Str?", viewModel.uiState.value.messages.first().text)
    }

    @Test
    fun testStartupReusesRecentWelcomeOnlySessionInsteadOfCreatingDuplicates() = runTest(testDispatcher) {
        val chatRepo = FakeChatRepository()
        val now = 2_000_000_000_000L
        val oneHourAgo = now - (60L * 60L * 1000L)

        chatRepo.createOrUpdateSession(
            ChatSession(
                sessionId = "session-$oneHourAgo",
                title = ChatTitleFormatter.DEFAULT_CHAT_TITLE,
                createdAt = oneHourAgo,
                lastActiveAt = oneHourAgo
            )
        )
        chatRepo.insertMessage(
            ChatMessage(
                sessionId = "session-$oneHourAgo",
                sender = "agent",
                text = "Hey! I'm **TagAlong**, your Street Art Companion. Ask me about nearby murals, walking tours, or street art styles.",
                timestamp = oneHourAgo
            )
        )

        val viewModel = TagAlongViewModel(
            runner = null,
            chatRepository = chatRepo,
            clock = { now }
        )
        advanceUntilIdle()

        assertEquals("session-$oneHourAgo", viewModel.uiState.value.sessionId)
        assertEquals(1, chatRepo.getAllSessions().first().size)
    }
}
