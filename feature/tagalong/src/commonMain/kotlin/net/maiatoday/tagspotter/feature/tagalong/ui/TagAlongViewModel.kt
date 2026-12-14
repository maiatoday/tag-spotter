package net.maiatoday.tagspotter.feature.tagalong.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.adk.kt.events.Event
import com.google.adk.kt.runners.Runner
import com.google.adk.kt.sessions.SessionKey
import com.google.adk.kt.types.Blob
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.Part
import net.maiatoday.tagspotter.core.agent.ChatTitleFormatter
import net.maiatoday.tagspotter.core.agent.ChatTitleGenerator
import net.maiatoday.tagspotter.core.agent.TagAlongAgentFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.maiatoday.tagspotter.core.a2ui.A2UIAction
import net.maiatoday.tagspotter.core.a2ui.A2UIRendererEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.maiatoday.tagspotter.core.database.ChatMessage
import net.maiatoday.tagspotter.core.database.ChatRepository
import net.maiatoday.tagspotter.core.database.ChatSession
import net.maiatoday.tagspotter.core.database.epochMillis
import net.maiatoday.tagspotter.core.location.GoogleMapsRouteUrlBuilder
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.location.RouteWaypoint
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotOrigin
import net.maiatoday.tagspotter.core.model.generateUuid
import net.maiatoday.tagspotter.core.photo.PhotoProcessor
import net.maiatoday.tagspotter.core.sync.HybridSpotRepository
import net.maiatoday.tagspotter.core.sync.SpotMutationResult
import net.maiatoday.tagspotter.core.ui.MapFocusTarget
import net.maiatoday.tagspotter.core.ui.MapMarker

enum class TagAlongSender {
    USER,
    AGENT
}

data class TagAlongMessage(
    val id: String,
    val sender: TagAlongSender,
    val text: String? = null,
    val a2uiPayload: String? = null,
    val surfaceIds: List<String> = emptyList(),
    val photoUri: String? = null,
    val timestamp: Long = 0L
)

data class TagAlongUiState(
    val sessionId: String = "session-default",
    val messages: List<TagAlongMessage> = emptyList(),
    val isGenerating: Boolean = false,
    val isOffline: Boolean = false,
    val offlineMessage: String? = null,
    val mapCenterLat: Double = 52.4972,
    val mapCenterLng: Double = 13.2415,
    val hasExplicitMapFocus: Boolean = false,
    val mapZoom: Double = 14.0,
    val focusedTitle: String = "Nearby Street Art",
    val focusedMapTarget: MapFocusTarget? = null,
    val mapMarkers: List<MapMarker> = emptyList(),
    val inputText: String = "",
    val attachedPhotoUri: String? = null,
    val isA2uiDebugMode: Boolean = false,
    val isRichUiEnabled: Boolean = true
)

sealed interface TagAlongNavEvent {
    data class OpenSpotDetail(val spotId: Long) : TagAlongNavEvent
    data class ViewOnMainMap(val target: MapFocusTarget) : TagAlongNavEvent
    data class OpenExternalUrl(val url: String) : TagAlongNavEvent
}

fun interface TagAlongRunnerProvider {
    fun getRunner(): Runner?
    fun getRunner(richUiEnabled: Boolean): Runner? = getRunner()
}

class TagAlongViewModel(
    private val runner: Runner? = null,
    private val chatRepository: ChatRepository,
    private val locationProvider: LocationProvider? = null,
    private val hybridSpotRepository: HybridSpotRepository? = null,
    private val photoProcessor: PhotoProcessor? = null,
    private val initialSessionId: String? = null,
    private val runnerProvider: TagAlongRunnerProvider? = null,
    private val chatTitleGenerator: ChatTitleGenerator? = null,
    private val clock: () -> Long = { epochMillis() }
) : ViewModel() {

    private fun resolveRunner(richUiEnabled: Boolean = _uiState.value.isRichUiEnabled): Runner? =
        runnerProvider?.getRunner(richUiEnabled) ?: runner

    private val _navigationEvents = MutableSharedFlow<TagAlongNavEvent>(extraBufferCapacity = 8)
    val navigationEvents: SharedFlow<TagAlongNavEvent> = _navigationEvents.asSharedFlow()

    private val _uiState = MutableStateFlow(
        TagAlongUiState(
            sessionId = initialSessionId ?: DEFAULT_SESSION_ID
        )
    )
    val uiState: StateFlow<TagAlongUiState> = _uiState.asStateFlow()

    val allSessions: StateFlow<List<ChatSession>> = chatRepository.getAllSessions()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    var engine: A2UIRendererEngine? = null
        private set

    private var renderLoopJob: Job? = null
    private var outboundEventsJob: Job? = null
    private var nextFocusRequestId: Long = 1L
    private val manuallyRenamedSessionIds = mutableSetOf<String>()
    private val titleGenerationJobs = mutableMapOf<String, Job>()
    private val sendJobsBySession = mutableMapOf<String, MutableSet<Job>>()

    val activeSessionId: String
        get() = _uiState.value.sessionId

    fun attachEngine(rendererEngine: A2UIRendererEngine) {
        if (engine === rendererEngine && renderLoopJob?.isActive == true) return
        engine = rendererEngine

        renderLoopJob?.cancel()
        renderLoopJob = viewModelScope.launch {
            rendererEngine.runRenderLoop()
        }

        outboundEventsJob?.cancel()
        outboundEventsJob = viewModelScope.launch {
            rendererEngine.outboundEvents.collect { action ->
                handleAction(action)
            }
        }

        reapplyA2UIPayloads(rendererEngine)

        if (_uiState.value.isA2uiDebugMode) {
            logActiveA2uiSchema(rendererEngine)
        }
    }

    fun toggleA2uiDebugMode() {
        val nextEnabled = !_uiState.value.isA2uiDebugMode
        _uiState.update { it.copy(isA2uiDebugMode = nextEnabled) }
        if (nextEnabled) {
            logActiveA2uiSchema()
        }
    }

    fun toggleRichUi() {
        setRichUiEnabled(!_uiState.value.isRichUiEnabled)
    }

    fun setRichUiEnabled(enabled: Boolean) {
        _uiState.update { it.copy(isRichUiEnabled = enabled) }
    }

    fun logActiveA2uiSchema(rendererEngine: A2UIRendererEngine? = engine): String? {
        val targetEngine = rendererEngine ?: return null
        return logA2uiSchema(targetEngine)
    }

    fun switchEngine(newEngine: A2UIRendererEngine) {
        engine?.clearSurfaces()
        attachEngine(newEngine)
    }

    private fun reapplyA2UIPayloads(rendererEngine: A2UIRendererEngine) {
        _uiState.update { state ->
            val updated = state.messages.map { msg ->
                if (!msg.a2uiPayload.isNullOrBlank()) {
                    val ids = try {
                        rendererEngine.processProtocolMessage(msg.a2uiPayload)
                    } catch (_: Exception) {
                        emptyList()
                    }
                    msg.copy(surfaceIds = ids)
                } else msg
            }
            state.copy(messages = updated)
        }
    }

    fun startNewConversation(rendererEngine: A2UIRendererEngine? = null) {
        val targetEngine = rendererEngine ?: engine
        targetEngine?.clearSurfaces()
        viewModelScope.launch {
            val now = epochMillis()
            val newSessionId = "session-$now"
            chatRepository.createOrUpdateSession(
                ChatSession(
                    sessionId = newSessionId,
                    title = ChatTitleFormatter.DEFAULT_CHAT_TITLE,
                    createdAt = now,
                    lastActiveAt = now
                )
            )
            val welcomeText = DEFAULT_WELCOME_TEXT
            val initialMsg = TagAlongMessage(
                id = "init-welcome-$now",
                sender = TagAlongSender.AGENT,
                text = welcomeText,
                timestamp = now
            )
            chatRepository.insertMessage(
                ChatMessage(
                    sessionId = newSessionId,
                    sender = "agent",
                    text = welcomeText,
                    timestamp = initialMsg.timestamp
                )
            )
            _uiState.update {
                it.copy(
                    sessionId = newSessionId,
                    messages = listOf(initialMsg),
                    inputText = "",
                    attachedPhotoUri = null,
                    isGenerating = false
                )
            }
        }
    }

    fun switchSession(targetSessionId: String, rendererEngine: A2UIRendererEngine? = null) {
        val targetEngine = rendererEngine ?: engine
        if (rendererEngine != null && engine !== rendererEngine) {
            attachEngine(rendererEngine)
        }
        targetEngine?.clearSurfaces()
        viewModelScope.launch {
            val dbMessages = chatRepository.getMessagesListForSession(targetSessionId)
            val uiMessages = dbMessages.map { msg ->
                val uiMsg = msg.toUiMessage(targetEngine)
                val payload = msg.a2uiPayloadJson
                if (!payload.isNullOrBlank()) {
                    syncMapWithA2UI(payload)
                }
                uiMsg
            }
            _uiState.update {
                it.copy(
                    sessionId = targetSessionId,
                    messages = uiMessages,
                    inputText = "",
                    attachedPhotoUri = null,
                    isGenerating = false
                )
            }
            resolveRunner()?.let { activeRunner ->
                ensureAndSeedAdkSession(activeRunner, targetSessionId, dbMessages)
            }
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        val sanitized = ChatTitleFormatter.sanitizeTitle(newTitle) ?: return
        manuallyRenamedSessionIds.add(sessionId)
        titleGenerationJobs.remove(sessionId)?.cancel()
        viewModelScope.launch {
            val existing = chatRepository.getSessionById(sessionId) ?: return@launch
            chatRepository.createOrUpdateSession(existing.copy(title = sanitized))
        }
    }

    private suspend fun updateSessionActivityAndMaybeName(
        sessionId: String,
        typedMessage: String,
        timestamp: Long,
        priorMessages: List<ChatMessage>
    ) {
        val existing = chatRepository.getSessionById(sessionId) ?: ChatSession(
            sessionId = sessionId,
            title = ChatTitleFormatter.DEFAULT_CHAT_TITLE,
            createdAt = timestamp,
            lastActiveAt = timestamp
        )
        val updatedLastActiveAt = maxOf(existing.lastActiveAt, timestamp)

        val hasPriorTypedUserMessage = priorMessages.any { it.sender == "user" && it.text.isNotBlank() }
        val hasDefaultTitle = existing.title.isBlank() || existing.title == ChatTitleFormatter.DEFAULT_CHAT_TITLE
        val shouldAutoName = typedMessage.isNotBlank() &&
            sessionId !in manuallyRenamedSessionIds &&
            !hasPriorTypedUserMessage &&
            hasDefaultTitle

        if (!shouldAutoName) {
            chatRepository.createOrUpdateSession(existing.copy(lastActiveAt = updatedLastActiveAt))
            return
        }

        val fallbackTitle = ChatTitleFormatter.fallbackTitle(typedMessage)
        chatRepository.createOrUpdateSession(
            existing.copy(
                title = fallbackTitle,
                lastActiveAt = updatedLastActiveAt
            )
        )

        val generator = chatTitleGenerator ?: return
        titleGenerationJobs.remove(sessionId)?.cancel()
        titleGenerationJobs[sessionId] = viewModelScope.launch {
            try {
                val generated = runCatching { generator.generateTitle(typedMessage) }.getOrNull()
                val cleaned = generated?.let { ChatTitleFormatter.sanitizeTitle(it) }
                if (!cleaned.isNullOrBlank() && sessionId !in manuallyRenamedSessionIds) {
                    val latest = chatRepository.getSessionById(sessionId)
                    if (latest != null && (
                            latest.title == fallbackTitle ||
                                latest.title == ChatTitleFormatter.DEFAULT_CHAT_TITLE ||
                                latest.title.isBlank()
                            )
                    ) {
                        chatRepository.createOrUpdateSession(latest.copy(title = cleaned))
                    }
                }
            } finally {
                titleGenerationJobs.remove(sessionId)
            }
        }
    }

    fun deleteSession(sessionId: String, rendererEngine: A2UIRendererEngine? = null) {
        val targetEngine = rendererEngine ?: engine
        manuallyRenamedSessionIds.remove(sessionId)
        titleGenerationJobs.remove(sessionId)?.cancel()
        sendJobsBySession.remove(sessionId)?.forEach { it.cancel() }
        viewModelScope.launch {
            chatRepository.deleteSession(sessionId)
            chatRepository.deleteMessagesForSession(sessionId)
            lastRunnerBySession.remove(sessionId)
            val runnersToClean = buildSet {
                usedRunnersBySession.remove(sessionId)?.let { addAll(it) }
                resolveRunner()?.let { add(it) }
            }
            runnersToClean.forEach { activeRunner ->
                runCatching {
                    activeRunner.sessionService.deleteSession(
                        SessionKey(
                            appName = activeRunner.appName,
                            userId = ADK_USER_ID,
                            id = sessionId
                        )
                    )
                }
            }

            if (sessionId == activeSessionId) {
                val remainingSessions = chatRepository.getAllSessions().first().filter { it.sessionId != sessionId }
                if (remainingSessions.isNotEmpty()) {
                    val nextSession = remainingSessions.first()
                    switchSession(nextSession.sessionId, targetEngine)
                } else {
                    startNewConversation(targetEngine)
                }
            }
        }
    }

    private suspend fun ensureAndSeedAdkSession(
        activeRunner: Runner,
        sessionId: String,
        persistedMessages: List<ChatMessage>,
        richUiEnabled: Boolean = _uiState.value.isRichUiEnabled
    ) {
        runCatching {
            val sessionService = activeRunner.sessionService
            val sessionKey = SessionKey(
                appName = activeRunner.appName,
                userId = ADK_USER_ID,
                id = sessionId
            )
            val previousRunner = lastRunnerBySession[sessionId]
            val switchedRunner = previousRunner != null && previousRunner !== activeRunner
            usedRunnersBySession.getOrPut(sessionId) { mutableSetOf() }.add(activeRunner)
            lastRunnerBySession[sessionId] = activeRunner

            var session = sessionService.getSession(sessionKey)
            if (switchedRunner && session != null) {
                sessionService.deleteSession(sessionKey)
                session = null
            }
            if (session == null) {
                session = sessionService.createSession(sessionKey)
            }

            if (session.events.isNotEmpty()) return@runCatching

            val agentAuthor = activeRunner.agent.name.ifBlank { TagAlongAgentFactory.AGENT_NAME }
            persistedMessages.forEachIndexed { index, msg ->
                val isUser = msg.sender == "user"
                val trimmedText = msg.text.trim()
                if (!isUser && trimmedText in WELCOME_TEXTS && msg.a2uiPayloadJson.isNullOrBlank()) {
                    return@forEachIndexed
                }
                val contentText = if (richUiEnabled) {
                    trimmedText.ifBlank { msg.a2uiPayloadJson?.trim().orEmpty() }
                } else {
                    trimmedText
                }
                if (contentText.isBlank()) {
                    return@forEachIndexed
                }

                val event = Event(
                    invocationId = "seed-$sessionId-$index",
                    author = if (isUser) "user" else agentAuthor,
                    content = Content(
                        role = if (isUser) "user" else "model",
                        parts = listOf(Part(text = contentText))
                    ),
                    timestamp = if (msg.timestamp > 0L) msg.timestamp else epochMillis()
                )
                sessionService.appendEvent(session, event)
            }
        }
    }

    init {
        viewModelScope.launch {
            loadSessionMessages()
            initMapFromSources()
        }
    }

    private suspend fun loadSessionMessages() {
        val targetSessionId = resolveStartupSessionId()
        val now = clock()
        if (chatRepository.getSessionById(targetSessionId) == null) {
            chatRepository.createOrUpdateSession(
                ChatSession(
                    sessionId = targetSessionId,
                    title = ChatTitleFormatter.DEFAULT_CHAT_TITLE,
                    createdAt = now,
                    lastActiveAt = now
                )
            )
        }
        val existing = chatRepository.getMessagesListForSession(targetSessionId)
        if (existing.isNotEmpty()) {
            val uiMessages = existing.map { m ->
                val uiMsg = m.toUiMessage()
                val payload = m.a2uiPayloadJson
                if (!payload.isNullOrBlank()) {
                    syncMapWithA2UI(payload)
                }
                uiMsg
            }
            _uiState.update { it.copy(sessionId = targetSessionId, messages = uiMessages) }
            resolveRunner()?.let { activeRunner ->
                ensureAndSeedAdkSession(activeRunner, targetSessionId, existing)
            }
        } else {
            val welcomeText = DEFAULT_WELCOME_TEXT
            val initialMsg = TagAlongMessage(
                id = "init-welcome",
                sender = TagAlongSender.AGENT,
                text = welcomeText,
                timestamp = now
            )
            _uiState.update { it.copy(sessionId = targetSessionId, messages = listOf(initialMsg)) }
            chatRepository.insertMessage(
                ChatMessage(
                    sessionId = targetSessionId,
                    sender = "agent",
                    text = welcomeText,
                    timestamp = initialMsg.timestamp
                )
            )
        }
    }

    private suspend fun resolveStartupSessionId(): String {
        if (initialSessionId != null) return initialSessionId

        val now = clock()
        val sessions = chatRepository.getAllSessions().first()
            .sortedByDescending { it.lastActiveAt }
        val recentSessions = sessions.filter { session ->
            now - session.lastActiveAt <= RECENT_SESSION_MAX_AGE_MILLIS
        }

        if (recentSessions.isNotEmpty()) {
            val recentWithContent = recentSessions.firstOrNull { session ->
                chatRepository.getMessagesListForSession(session.sessionId).hasConversationContent()
            }
            return (recentWithContent ?: recentSessions.first()).sessionId
        }

        return createUniqueSessionId(
            now = now,
            existingIds = sessions.map { it.sessionId }.toSet()
        )
    }

    private fun List<ChatMessage>.hasConversationContent(): Boolean = any { msg ->
        msg.sender == "user" ||
            !msg.a2uiPayloadJson.isNullOrBlank() ||
            !msg.imagePath.isNullOrBlank() ||
            msg.text.trim() !in WELCOME_TEXTS
    }

    private fun createUniqueSessionId(now: Long, existingIds: Set<String>): String {
        val base = "session-$now"
        if (base !in existingIds) return base
        var suffix = 1
        while ("$base-$suffix" in existingIds) {
            suffix++
        }
        return "$base-$suffix"
    }

    private suspend fun initMapFromSources() {
        if (_uiState.value.hasExplicitMapFocus) return
        if (locationProvider != null) {
            try {
                val loc = locationProvider.getCurrentLocation()
                if (loc != null && !loc.isFallback && (loc.latitude != 0.0 || loc.longitude != 0.0)) {
                    _uiState.update {
                        if (it.hasExplicitMapFocus) {
                            it
                        } else {
                            it.copy(
                                mapCenterLat = loc.latitude,
                                mapCenterLng = loc.longitude,
                                hasExplicitMapFocus = true
                            )
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun onInputTextChanged(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun onPhotoAttached(uri: String) {
        _uiState.update { it.copy(attachedPhotoUri = uri) }
        if (photoProcessor != null) {
            viewModelScope.launch {
                try {
                    val metadata = photoProcessor.extractMetadataFromUri(uri)
                    val photoLat = metadata?.latitude
                    val photoLon = metadata?.longitude
                    if (photoLat != null && photoLon != null) {
                        _uiState.update {
                            it.copy(
                                mapCenterLat = photoLat,
                                mapCenterLng = photoLon,
                                hasExplicitMapFocus = true
                            )
                        }
                    }
                    photoProcessor.createThumbnailFromUri(uri)
                } catch (_: Exception) {}
            }
        }
    }

    fun onClearPhoto() {
        _uiState.update { it.copy(attachedPhotoUri = null) }
    }

    fun sendMessage(
        text: String = _uiState.value.inputText,
        photoUri: String? = _uiState.value.attachedPhotoUri
    ) {
        val trimmed = text.trim()
        val currentPhoto = photoUri

        if (trimmed.isBlank() && currentPhoto == null) return

        val currentSessionId = _uiState.value.sessionId
        val userTimestamp = epochMillis()
        val userMsg = TagAlongMessage(
            id = "user-$userTimestamp",
            sender = TagAlongSender.USER,
            text = trimmed.ifBlank { null },
            photoUri = currentPhoto,
            timestamp = userTimestamp
        )

        _uiState.update { state ->
            state.copy(
                messages = state.messages + userMsg,
                inputText = "",
                attachedPhotoUri = null
            )
        }

        val userChatMessage = ChatMessage(
            sessionId = currentSessionId,
            sender = "user",
            text = trimmed,
            imagePath = currentPhoto,
            timestamp = userTimestamp
        )

        val richUiEnabled = _uiState.value.isRichUiEnabled
        val activeRunner = resolveRunner(richUiEnabled)
        if (activeRunner == null) {
            val offlineText = "I'm currently in offline mode. You can still explore the mock catalog chips and view local murals on the map!"
            val agentMsg = TagAlongMessage(
                id = "agent-${epochMillis()}",
                sender = TagAlongSender.AGENT,
                text = offlineText,
                timestamp = epochMillis()
            )
            _uiState.update { state ->
                state.copy(
                    isOffline = true,
                    offlineMessage = "Agent runner not configured (offline mode)",
                    messages = state.messages + agentMsg
                )
            }
            viewModelScope.launch {
                val priorMessages = chatRepository.getMessagesListForSession(currentSessionId)
                chatRepository.insertMessage(userChatMessage)
                updateSessionActivityAndMaybeName(
                    sessionId = currentSessionId,
                    typedMessage = trimmed,
                    timestamp = userTimestamp,
                    priorMessages = priorMessages
                )
                chatRepository.insertMessage(
                    ChatMessage(
                        sessionId = currentSessionId,
                        sender = "agent",
                        text = offlineText,
                        timestamp = agentMsg.timestamp
                    )
                )
            }
            return
        }

        _uiState.update { it.copy(isGenerating = true, isOffline = false, offlineMessage = null) }
        val agentMsgId = "agent-${epochMillis()}"

        _uiState.update { state ->
            state.copy(
                messages = state.messages + TagAlongMessage(
                    id = agentMsgId,
                    sender = TagAlongSender.AGENT,
                    text = "",
                    timestamp = epochMillis()
                )
            )
        }

        val sendJob = viewModelScope.launch {
            val priorMessages = chatRepository.getMessagesListForSession(currentSessionId)
            chatRepository.insertMessage(userChatMessage)
            updateSessionActivityAndMaybeName(
                sessionId = currentSessionId,
                typedMessage = trimmed,
                timestamp = userTimestamp,
                priorMessages = priorMessages
            )
            ensureAndSeedAdkSession(activeRunner, currentSessionId, priorMessages, richUiEnabled)

            var accumulated = ""
            var receivedPartials = false
            var lastProcessedPayload: String? = null
            var lastSurfaceIds: List<String> = emptyList()
            try {
                val parts = mutableListOf<Part>()
                var contextLat: Double? = null
                var contextLon: Double? = null
                var resolvedThumbPath: String? = null

                if (!currentPhoto.isNullOrBlank()) {
                    var addedBytes = false
                    if (photoProcessor != null) {
                        runCatching {
                            val bytes = photoProcessor.decodeScaledBitmap(currentPhoto, maxDimension = 1024)
                            if (bytes != null && bytes.isNotEmpty()) {
                                parts.add(Part(inlineData = Blob(mimeType = "image/jpeg", data = bytes)))
                                addedBytes = true
                            }
                        }
                        val metadata = runCatching { photoProcessor.extractMetadataFromUri(currentPhoto) }.getOrNull()
                        if (metadata?.latitude != null && metadata.longitude != null) {
                            contextLat = metadata.latitude
                            contextLon = metadata.longitude
                        }
                        resolvedThumbPath = runCatching { photoProcessor.createThumbnailFromUri(currentPhoto) }.getOrNull()
                    }
                    val photoDescriptor = if (addedBytes) {
                        "User attached photo (binary JPEG image included): $currentPhoto"
                    } else {
                        "User attached photo URI: $currentPhoto"
                    }
                    parts.add(Part(text = photoDescriptor))
                }

                if (contextLat == null || contextLon == null) {
                    val deviceLoc = runCatching { locationProvider?.getCurrentLocation() }.getOrNull()
                    if (deviceLoc != null && (deviceLoc.latitude != 0.0 || deviceLoc.longitude != 0.0)) {
                        contextLat = deviceLoc.latitude
                        contextLon = deviceLoc.longitude
                    }
                }

                val contextFields = buildList {
                    if (contextLat != null && contextLon != null) {
                        add("latitude=$contextLat")
                        add("longitude=$contextLon")
                    }
                    if (!currentPhoto.isNullOrBlank()) {
                        add("imagePath=$currentPhoto")
                    }
                    if (!resolvedThumbPath.isNullOrBlank()) {
                        add("thumbnailPath=$resolvedThumbPath")
                    }
                }
                if (contextFields.isNotEmpty()) {
                    parts.add(Part(text = "[Context: ${contextFields.joinToString(", ")}]"))
                }

                if (trimmed.isNotBlank()) {
                    parts.add(Part(text = trimmed))
                }
                val content = Content(role = "user", parts = parts)

                activeRunner.runAsync(
                    ADK_USER_ID,
                    currentSessionId,
                    "inv-${epochMillis()}",
                    content,
                    emptyMap()
                ).collect { event ->
                    // Ignore user-echoed events and intermediate tool-call / tool-response turns.
                    if (event.author == "user") return@collect
                    if (event.functionCalls().isNotEmpty() || event.functionResponses().isNotEmpty()) {
                        return@collect
                    }

                    val chunk = event.content?.parts?.mapNotNull { it.text }?.joinToString("") ?: ""
                    if (chunk.isEmpty()) return@collect

                    if (event.partial) {
                        accumulated += chunk
                        receivedPartials = true
                    } else {
                        if (receivedPartials) {
                            // Final non-partial aggregated event replaces accumulated partials without duplication.
                            accumulated = chunk
                            receivedPartials = false
                        } else if (chunk != accumulated) {
                            accumulated = if (accumulated.isEmpty()) chunk else "$accumulated\n$chunk"
                        }
                    }

                    val (prose, extractedPayload) = extractTextAndA2UIPayload(
                        accumulated,
                        requireRecognizedA2ui = !richUiEnabled
                    )
                    val a2uiPayload = if (richUiEnabled) extractedPayload else null
                    if (richUiEnabled && !a2uiPayload.isNullOrBlank() && a2uiPayload != lastProcessedPayload) {
                        lastProcessedPayload = a2uiPayload
                        lastSurfaceIds = if (engine != null) {
                            try {
                                engine!!.processProtocolMessage(a2uiPayload)
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else emptyList()
                        syncMapWithA2UI(a2uiPayload)
                    }

                    _uiState.update { state ->
                        val updated = state.messages.map { msg ->
                            if (msg.id == agentMsgId) {
                                msg.copy(
                                    text = prose.ifBlank { null },
                                    a2uiPayload = a2uiPayload,
                                    surfaceIds = if (richUiEnabled) lastSurfaceIds else emptyList()
                                )
                            } else msg
                        }
                        state.copy(messages = updated)
                    }
                }

                val (finalProse, extractedFinalPayload) = extractTextAndA2UIPayload(
                    accumulated,
                    requireRecognizedA2ui = !richUiEnabled
                )
                val finalPayload = if (richUiEnabled) extractedFinalPayload else null
                val effectiveText = if (finalProse.isBlank() && finalPayload == null) {
                    "I searched the area, but couldn't find additional details for that request."
                } else {
                    finalProse
                }

                val finalSurfaceIds = if (richUiEnabled && !finalPayload.isNullOrBlank() && finalPayload != lastProcessedPayload && engine != null) {
                    try {
                        engine!!.processProtocolMessage(finalPayload)
                    } catch (_: Exception) {
                        emptyList()
                    }
                } else if (richUiEnabled) {
                    lastSurfaceIds
                } else {
                    emptyList()
                }

                _uiState.update { state ->
                    val updated = state.messages.map { msg ->
                        if (msg.id == agentMsgId) {
                            msg.copy(
                                text = effectiveText.ifBlank { null },
                                a2uiPayload = finalPayload,
                                surfaceIds = finalSurfaceIds
                            )
                        } else msg
                    }
                    state.copy(messages = updated)
                }

                if (chatRepository.getSessionById(currentSessionId) != null) {
                    chatRepository.insertMessage(
                        ChatMessage(
                            sessionId = currentSessionId,
                            sender = "agent",
                            text = effectiveText,
                            a2uiPayloadJson = finalPayload,
                            timestamp = epochMillis()
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorMsg = "⚠️ Unable to reach TagAlong agent (${e.message ?: "network error"}). Switched to offline mode."
                val safeAccumulated = if (richUiEnabled) {
                    accumulated
                } else {
                    extractTextAndA2UIPayload(accumulated, requireRecognizedA2ui = true).first
                }
                _uiState.update { state ->
                    val updated = state.messages.map { msg ->
                        if (msg.id == agentMsgId) {
                            msg.copy(text = if (safeAccumulated.isNotBlank()) "$safeAccumulated\n\n$errorMsg" else errorMsg)
                        } else msg
                    }
                    state.copy(
                        isOffline = true,
                        offlineMessage = e.message ?: "Agent connection failed",
                        messages = updated
                    )
                }
                if (chatRepository.getSessionById(currentSessionId) != null) {
                    runCatching {
                        chatRepository.insertMessage(
                            ChatMessage(
                                sessionId = currentSessionId,
                                sender = "agent",
                                text = errorMsg,
                                timestamp = epochMillis()
                            )
                        )
                    }
                }
            } finally {
                if (_uiState.value.sessionId == currentSessionId) {
                    _uiState.update { it.copy(isGenerating = false) }
                }
            }
        }
        sendJobsBySession.getOrPut(currentSessionId) { mutableSetOf() }.add(sendJob)
        sendJob.invokeOnCompletion {
            sendJobsBySession[currentSessionId]?.remove(sendJob)
            if (sendJobsBySession[currentSessionId]?.isEmpty() == true) {
                sendJobsBySession.remove(currentSessionId)
            }
        }
    }

    fun selectMockFixture(fixtureName: String, fixtureJson: String) {
        val fixtureMsgId = "fixture-${epochMillis()}"
        val introText = "Here is the simulated **$fixtureName** A2UI surface:"
        val surfaceIds = if (engine != null) {
            try {
                engine!!.processProtocolMessage(fixtureJson)
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()

        val msg = TagAlongMessage(
            id = fixtureMsgId,
            sender = TagAlongSender.AGENT,
            text = introText,
            a2uiPayload = fixtureJson,
            surfaceIds = surfaceIds,
            timestamp = epochMillis()
        )
        _uiState.update { it.copy(messages = it.messages + msg) }
        syncMapWithA2UI(fixtureJson)

        viewModelScope.launch {
            chatRepository.insertMessage(
                ChatMessage(
                    sessionId = _uiState.value.sessionId,
                    sender = "agent",
                    text = introText,
                    a2uiPayloadJson = fixtureJson,
                    timestamp = msg.timestamp
                )
            )
        }
    }

    fun handleAction(action: A2UIAction) {
        when (action) {
            is A2UIAction.ViewOnMap -> {
                if (action.latitude != 0.0 || action.longitude != 0.0) {
                    val focusTarget = MapFocusTarget(
                        latitude = action.latitude,
                        longitude = action.longitude,
                        title = action.title,
                        spotId = action.spotId,
                        requestId = nextFocusRequestId++
                    )
                    _uiState.update { state ->
                        val markers = state.mapMarkers.toMutableList()
                        if (markers.none { it.latitude == action.latitude && it.longitude == action.longitude }) {
                            markers.add(
                                MapMarker(
                                    id = (markers.size + 1).toLong(),
                                    latitude = action.latitude,
                                    longitude = action.longitude,
                                    category = "Art",
                                    status = "Active",
                                    title = action.title,
                                    onClick = {}
                                )
                            )
                        }
                        state.copy(
                            mapCenterLat = action.latitude,
                            mapCenterLng = action.longitude,
                            hasExplicitMapFocus = true,
                            focusedTitle = action.title,
                            focusedMapTarget = focusTarget,
                            mapMarkers = markers
                        )
                    }
                    _navigationEvents.tryEmit(TagAlongNavEvent.ViewOnMainMap(focusTarget))
                }
            }
            is A2UIAction.NavigateToStop -> {
                val stopTitle = "Stop #${action.stopIndex}: ${action.title}"
                val focusTarget = if (action.latitude != 0.0 || action.longitude != 0.0) {
                    MapFocusTarget(
                        latitude = action.latitude,
                        longitude = action.longitude,
                        title = stopTitle,
                        requestId = nextFocusRequestId++
                    )
                } else {
                    null
                }
                _uiState.update { state ->
                    state.copy(
                        mapCenterLat = action.latitude,
                        mapCenterLng = action.longitude,
                        hasExplicitMapFocus = true,
                        focusedTitle = stopTitle,
                        focusedMapTarget = focusTarget ?: state.focusedMapTarget
                    )
                }
                if (focusTarget != null) {
                    _navigationEvents.tryEmit(TagAlongNavEvent.ViewOnMainMap(focusTarget))
                }
            }
            is A2UIAction.OpenTourInGoogleMaps -> {
                val url = resolveGoogleMapsRouteUrl(
                    explicitUrl = action.url,
                    waypoints = action.waypoints.map { RouteWaypoint(it.latitude, it.longitude, it.title) }
                )
                if (url != null) {
                    _navigationEvents.tryEmit(TagAlongNavEvent.OpenExternalUrl(url))
                }
            }
            is A2UIAction.StarSpot -> {
                _uiState.update { state ->
                    val updated = state.mapMarkers.map { marker ->
                        if (marker.title.contains(action.spotId, ignoreCase = true)) {
                            marker.copy(isStarred = !marker.isStarred)
                        } else marker
                    }
                    state.copy(mapMarkers = updated)
                }
                if (hybridSpotRepository != null) {
                    viewModelScope.launch {
                        hybridSpotRepository.toggleSpotStar(action.spotId)
                    }
                }
            }
            is A2UIAction.AnswerQuiz -> {
                if (resolveRunner() != null) {
                    forwardClientEventToRunner(
                        eventName = "answer_quiz",
                        surfaceId = null,
                        context = mapOf(
                            "quizId" to action.quizId,
                            "optionId" to action.optionId,
                            "isCorrect" to action.isCorrect
                        )
                    )
                } else {
                    val feedbackText = if (action.isCorrect) {
                        "🎯 Spot on! That's the correct technique."
                    } else {
                        "❌ Not quite! Check the explanation on the card."
                    }
                    appendLocalAgentFeedback(feedbackText)
                }
            }
            is A2UIAction.Retry -> {
                val retryText = "🔄 Retrying card render..."
                val agentMsg = TagAlongMessage(
                    id = "msg-${epochMillis()}",
                    sender = TagAlongSender.AGENT,
                    text = retryText,
                    a2uiPayload = action.rawJson,
                    timestamp = epochMillis()
                )
                _uiState.update { it.copy(messages = it.messages + agentMsg) }
                viewModelScope.launch {
                    chatRepository.insertMessage(
                        ChatMessage(
                            sessionId = _uiState.value.sessionId,
                            sender = "agent",
                            text = retryText,
                            a2uiPayloadJson = action.rawJson,
                            timestamp = epochMillis()
                        )
                    )
                }
            }
            is A2UIAction.OpenSpotDetail -> {
                val spotTitle = "Spot #${action.spotId}"
                _uiState.update { it.copy(focusedTitle = spotTitle) }
                resolveAndEmitOpenSpotDetail(action.spotId)
            }
            is A2UIAction.ClientEvent -> {
                when (action.name) {
                    "focusMap", "viewOnMap" -> {
                        val lat = (action.context["latitude"] as? Number)?.toDouble()
                            ?: (action.context["lat"] as? Number)?.toDouble()
                            ?: action.context["latitude"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lat"]?.toString()?.toDoubleOrNull() ?: 0.0
                        val lng = (action.context["longitude"] as? Number)?.toDouble()
                            ?: (action.context["lng"] as? Number)?.toDouble()
                            ?: (action.context["lon"] as? Number)?.toDouble()
                            ?: action.context["longitude"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lng"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lon"]?.toString()?.toDoubleOrNull() ?: 0.0
                        val title = (action.context["title"] as? String) ?: "Selected Spot"
                        val spotId = (action.context["spotId"] ?: action.context["uuid"] ?: action.context["id"])?.toString()
                        if (lat != 0.0 || lng != 0.0) {
                            val focusTarget = MapFocusTarget(
                                latitude = lat,
                                longitude = lng,
                                title = title,
                                spotId = spotId,
                                requestId = nextFocusRequestId++
                            )
                            _uiState.update {
                                it.copy(
                                    mapCenterLat = lat,
                                    mapCenterLng = lng,
                                    hasExplicitMapFocus = true,
                                    focusedTitle = title,
                                    focusedMapTarget = focusTarget
                                )
                            }
                            _navigationEvents.tryEmit(TagAlongNavEvent.ViewOnMainMap(focusTarget))
                        }
                    }
                    "openSpotDetail", "open_spot_detail", "openDetail" -> {
                        val spotId = (action.context["spotId"] ?: action.context["uuid"] ?: action.context["id"])?.toString() ?: ""
                        _uiState.update { it.copy(focusedTitle = "Spot #$spotId") }
                        resolveAndEmitOpenSpotDetail(spotId)
                    }
                    "openGoogleMapsRoute", "open_tour_in_google_maps", "share_walking_tour" -> {
                        val explicitUrl = (action.context["url"] ?: action.context["googleMapsUrl"])?.toString()
                        val rawWaypoints = action.context["waypoints"] as? List<*>
                        val waypoints = rawWaypoints?.mapNotNull { item ->
                            val map = item as? Map<*, *> ?: return@mapNotNull null
                            val lat = (map["latitude"] as? Number)?.toDouble()
                                ?: (map["lat"] as? Number)?.toDouble()
                                ?: map["latitude"]?.toString()?.toDoubleOrNull()
                                ?: map["lat"]?.toString()?.toDoubleOrNull()
                                ?: return@mapNotNull null
                            val lon = (map["longitude"] as? Number)?.toDouble()
                                ?: (map["lng"] as? Number)?.toDouble()
                                ?: (map["lon"] as? Number)?.toDouble()
                                ?: map["longitude"]?.toString()?.toDoubleOrNull()
                                ?: map["lng"]?.toString()?.toDoubleOrNull()
                                ?: map["lon"]?.toString()?.toDoubleOrNull()
                                ?: return@mapNotNull null
                            val title = map["title"]?.toString()
                            RouteWaypoint(lat, lon, title)
                        } ?: emptyList()
                        val url = resolveGoogleMapsRouteUrl(explicitUrl, waypoints)
                        if (url != null) {
                            _navigationEvents.tryEmit(TagAlongNavEvent.OpenExternalUrl(url))
                        }
                    }
                    "save_spot", "saveSpot" -> {
                        val spotUuid = (action.context["spotId"] ?: action.context["uuid"] ?: action.context["id"])?.toString()
                        val title = (action.context["title"] ?: action.context["name"])?.toString() ?: "Saved Mural"
                        val artist = action.context["artist"]?.toString()
                        var lat = (action.context["latitude"] as? Number)?.toDouble()
                            ?: (action.context["lat"] as? Number)?.toDouble()
                            ?: action.context["latitude"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lat"]?.toString()?.toDoubleOrNull() ?: 0.0
                        var lon = (action.context["longitude"] as? Number)?.toDouble()
                            ?: (action.context["lng"] as? Number)?.toDouble()
                            ?: (action.context["lon"] as? Number)?.toDouble()
                            ?: action.context["longitude"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lng"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lon"]?.toString()?.toDoubleOrNull() ?: 0.0
                        val rawImageUrl = (action.context["imageUrl"] ?: action.context["photoUri"] ?: action.context["imageUri"] ?: action.context["imagePath"])?.toString()
                            ?: _uiState.value.attachedPhotoUri ?: ""
                        val category = action.context["category"]?.toString() ?: "graffiti"

                        viewModelScope.launch {
                            var thumbnailPath = rawImageUrl
                            if (rawImageUrl.isNotBlank() && photoProcessor != null) {
                                try {
                                    val thumb = photoProcessor.createThumbnailFromUri(rawImageUrl)
                                    if (!thumb.isNullOrBlank()) {
                                        thumbnailPath = thumb
                                    }
                                    if (lat == 0.0 && lon == 0.0) {
                                        val metadata = photoProcessor.extractMetadataFromUri(rawImageUrl)
                                        val photoLat = metadata?.latitude
                                        val photoLon = metadata?.longitude
                                        if (photoLat != null && photoLon != null) {
                                            lat = photoLat
                                            lon = photoLon
                                        }
                                    }
                                } catch (_: Exception) {}
                            }
                            if (lat == 0.0 && lon == 0.0) {
                                val deviceLoc = runCatching { locationProvider?.getCurrentLocation() }.getOrNull()
                                if (deviceLoc != null && (deviceLoc.latitude != 0.0 || deviceLoc.longitude != 0.0)) {
                                    lat = deviceLoc.latitude
                                    lon = deviceLoc.longitude
                                }
                            }

                            if (hybridSpotRepository != null) {
                                val normalizedCategory = category.trim().lowercase()
                                val tagsList = (action.context["tags"] as? List<*>)?.mapNotNull { it?.toString() }?.toMutableList() ?: mutableListOf("saved")
                                val finalCategory = if (normalizedCategory in Spot.CATEGORIES) {
                                    normalizedCategory
                                } else {
                                    if (!tagsList.any { it.equals(category.trim(), ignoreCase = true) }) {
                                        tagsList.add(category.trim())
                                    }
                                    "graffiti"
                                }

                                val spot = Spot(
                                    uuid = if (!spotUuid.isNullOrBlank()) spotUuid else generateUuid(),
                                    latitude = lat,
                                    longitude = lon,
                                    createdAt = epochMillis(),
                                    description = title,
                                    tags = tagsList,
                                    category = finalCategory,
                                    status = "active",
                                    artists = if (!artist.isNullOrBlank()) listOf(artist.trim()) else emptyList(),
                                    isPublic = false
                                )
                                hybridSpotRepository.saveSpot(
                                    spot = spot,
                                    imagePath = rawImageUrl,
                                    thumbnailPath = thumbnailPath
                                )
                            }

                            engine?.updateDataModel(
                                surfaceId = action.surfaceId,
                                path = "/spot/isSaved",
                                value = true
                            )

                            if (lat != 0.0 || lon != 0.0) {
                                _uiState.update { state ->
                                    val markers = state.mapMarkers.toMutableList()
                                    val existingIndex = markers.indexOfFirst { it.latitude == lat && it.longitude == lon }
                                    if (existingIndex >= 0) {
                                        markers[existingIndex] = markers[existingIndex].copy(
                                            title = title,
                                            status = "Saved"
                                        )
                                    } else {
                                        markers.add(
                                            MapMarker(
                                                id = (markers.size + 1).toLong(),
                                                latitude = lat,
                                                longitude = lon,
                                                category = "Mural",
                                                status = "Saved",
                                                title = title,
                                                onClick = {}
                                            )
                                        )
                                    }
                                    state.copy(
                                        mapCenterLat = lat,
                                        mapCenterLng = lon,
                                        hasExplicitMapFocus = true,
                                        focusedTitle = title,
                                        mapMarkers = markers
                                    )
                                }
                            }
                        }
                    }
                    "update_spot", "updateSpot" -> {
                        val spotUuid = (action.context["spotUuid"] ?: action.context["spotId"] ?: action.context["uuid"] ?: action.context["id"])?.toString().orEmpty()
                        val title = (action.context["title"] ?: action.context["name"])?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        val description = action.context["description"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        val resolvedDescription = when {
                            title != null && description != null && description != title -> "$title\n$description"
                            title != null -> title
                            description != null -> description
                            else -> null
                        }
                        val artist = action.context["artist"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        val artistsList = buildList {
                            artist?.let { add(it) }
                            (action.context["artists"] as? List<*>)?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }?.let { addAll(it) }
                        }.takeIf { it.isNotEmpty() }
                        val tagsList = (action.context["tags"] as? List<*>)?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }?.takeIf { it.isNotEmpty() }
                        val category = action.context["category"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        val status = action.context["status"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        val artworkDate = action.context["artworkDate"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        val lat = (action.context["latitude"] as? Number)?.toDouble()
                            ?: (action.context["lat"] as? Number)?.toDouble()
                            ?: action.context["latitude"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lat"]?.toString()?.toDoubleOrNull()
                        val lon = (action.context["longitude"] as? Number)?.toDouble()
                            ?: (action.context["lng"] as? Number)?.toDouble()
                            ?: (action.context["lon"] as? Number)?.toDouble()
                            ?: action.context["longitude"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lng"]?.toString()?.toDoubleOrNull()
                            ?: action.context["lon"]?.toString()?.toDoubleOrNull()
                        val rawImagePath = (action.context["imagePath"] ?: action.context["imageUrl"] ?: action.context["photoUri"] ?: action.context["imageUri"])?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        val rawThumbPath = action.context["thumbnailPath"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

                        viewModelScope.launch {
                            val repo = hybridSpotRepository ?: return@launch
                            var resolvedThumb = rawThumbPath
                            if (!rawImagePath.isNullOrBlank() && resolvedThumb.isNullOrBlank() && photoProcessor != null) {
                                resolvedThumb = runCatching { photoProcessor.createThumbnailFromUri(rawImagePath) }.getOrNull()
                            }
                            when (
                                val result = repo.updateSpot(
                                    uuid = spotUuid,
                                    description = resolvedDescription,
                                    category = category,
                                    artists = artistsList,
                                    tags = tagsList,
                                    status = status,
                                    artworkDate = artworkDate,
                                    latitude = lat,
                                    longitude = lon,
                                    imagePath = rawImagePath,
                                    thumbnailPath = resolvedThumb,
                                    timestamp = epochMillis()
                                )
                            ) {
                                is SpotMutationResult.Success -> {
                                    engine?.updateDataModel(
                                        surfaceId = action.surfaceId,
                                        path = "/spot/isSaved",
                                        value = true
                                    )
                                    appendLocalAgentFeedback("Updated spot (${result.updatedFields.joinToString(", ")}).")
                                }
                                SpotMutationResult.NotOwner -> {
                                    appendLocalAgentFeedback("You can only update spots that you own.")
                                }
                                SpotMutationResult.NotFound -> {
                                    appendLocalAgentFeedback("Couldn't find that spot to update.")
                                }
                                is SpotMutationResult.ValidationError -> {
                                    appendLocalAgentFeedback(result.message)
                                }
                            }
                        }
                    }
                    "add_note", "addNote" -> {
                        val spotUuid = (action.context["spotUuid"] ?: action.context["spotId"] ?: action.context["uuid"] ?: action.context["id"])?.toString().orEmpty()
                        val noteText = (action.context["noteText"] ?: action.context["note"] ?: action.context["text"])?.toString().orEmpty()

                        viewModelScope.launch {
                            val repo = hybridSpotRepository ?: return@launch
                            when (
                                val result = repo.addNoteToSpot(
                                    uuid = spotUuid,
                                    noteText = noteText,
                                    timestamp = epochMillis()
                                )
                            ) {
                                is SpotMutationResult.Success -> {
                                    engine?.updateDataModel(
                                        surfaceId = action.surfaceId,
                                        path = "/spot/noteAdded",
                                        value = true
                                    )
                                    appendLocalAgentFeedback("Added note to spot.")
                                }
                                SpotMutationResult.NotOwner -> {
                                    appendLocalAgentFeedback("You can only add notes to spots that you own.")
                                }
                                SpotMutationResult.NotFound -> {
                                    appendLocalAgentFeedback("Couldn't find that spot to add a note.")
                                }
                                is SpotMutationResult.ValidationError -> {
                                    appendLocalAgentFeedback(result.message)
                                }
                            }
                        }
                    }
                    "toggle_star", "toggleStar" -> {
                        val spotUuid = (action.context["spotId"] ?: action.context["uuid"] ?: action.context["id"])?.toString() ?: ""
                        viewModelScope.launch {
                            val newStarred = if (hybridSpotRepository != null && spotUuid.isNotBlank()) {
                                hybridSpotRepository.toggleSpotStar(spotUuid)
                            } else {
                                val current = _uiState.value.mapMarkers.firstOrNull {
                                    it.title.contains(spotUuid, ignoreCase = true) || it.id.toString() == spotUuid
                                }?.isStarred ?: false
                                !current
                            }

                            engine?.updateDataModel(
                                surfaceId = action.surfaceId,
                                path = "/spot/isStarred",
                                value = newStarred
                            )

                            _uiState.update { state ->
                                val updated = state.mapMarkers.map { marker ->
                                    if (marker.title.contains(spotUuid, ignoreCase = true) || marker.id.toString() == spotUuid) {
                                        marker.copy(isStarred = newStarred)
                                    } else marker
                                }
                                state.copy(mapMarkers = updated)
                            }
                        }
                    }
                    "filter_by_style", "filterByStyle" -> {
                        val style = action.context["style"]?.toString()?.trim().orEmpty()
                        if (style.isNotBlank()) {
                            handleFilterByStyle(style, action)
                        }
                    }
                    else -> {
                        if (resolveRunner() != null) {
                            forwardClientEventToRunner(
                                eventName = action.name,
                                surfaceId = action.surfaceId,
                                context = action.context
                            )
                        } else {
                            when (action.name) {
                                "answer_quiz", "submit_quiz" -> {
                                    val selected = (action.context["selectedOption"] ?: action.context["optionId"])?.toString()
                                    val msg = if (!selected.isNullOrBlank()) {
                                        "🎯 Answer submitted: $selected"
                                    } else {
                                        "🎯 Quiz answer submitted!"
                                    }
                                    appendLocalAgentFeedback(msg)
                                }
                            }
                        }
                    }
                }
            }
            is A2UIAction.ClientError -> {
                println("A2UI ClientError [${action.code}]: ${action.message}")
            }
            is A2UIAction.Custom -> {
                // Custom action hook
            }
        }
    }

    private fun resolveAndEmitOpenSpotDetail(rawSpotId: String) {
        val trimmed = rawSpotId.trim()
        if (trimmed.isBlank()) return

        val directId = trimmed.toLongOrNull()
        if (directId != null) {
            if (directId > 0L) {
                _navigationEvents.tryEmit(TagAlongNavEvent.OpenSpotDetail(directId))
            }
            return
        }

        val repo = hybridSpotRepository ?: return
        viewModelScope.launch {
            val spotDetails = runCatching { repo.getSpotByUuid(trimmed) }.getOrNull()
            val localId = spotDetails?.spot?.id ?: 0L
            if (localId > 0L) {
                _navigationEvents.emit(TagAlongNavEvent.OpenSpotDetail(localId))
            }
        }
    }

    private fun handleFilterByStyle(style: String, action: A2UIAction.ClientEvent) {
        val targetSessionId = _uiState.value.sessionId
        val richUiEnabled = _uiState.value.isRichUiEnabled
        viewModelScope.launch {
            val allSpots = hybridSpotRepository?.let { repo ->
                runCatching { repo.getAllSpots() }.getOrDefault(emptyList())
            }.orEmpty()

            val matching = allSpots.filter { detail ->
                detail.spot.tags.any { it.trim().equals(style, ignoreCase = true) } ||
                    detail.spot.category.trim().equals(style, ignoreCase = true)
            }.distinctBy { it.spot.uuid }

            if (matching.isNotEmpty()) {
                val topMatches = matching.take(MAX_STYLE_FILTER_RESULTS)
                val matchTitles = topMatches.joinToString(", ") { detail ->
                    detail.spot.description.lines().firstOrNull()?.trim()?.take(40)
                        ?.ifBlank { "Untitled Mural" } ?: "Untitled Mural"
                }
                val introText = if (matching.size > topMatches.size) {
                    "Showing ${topMatches.size} of ${matching.size} cataloged spots tagged **$style**: $matchTitles"
                } else {
                    "Found ${matching.size} cataloged spot(s) matching **$style**: $matchTitles"
                }
                val now = epochMillis()
                val isStillActiveSession = _uiState.value.sessionId == targetSessionId

                if (richUiEnabled) {
                    val surfaceId = "style-filter-$now"
                    val payload = buildStyleFilterA2uiPayload(surfaceId, topMatches)
                    chatRepository.insertMessage(
                        ChatMessage(
                            sessionId = targetSessionId,
                            sender = "agent",
                            text = introText,
                            a2uiPayloadJson = payload,
                            timestamp = now
                        )
                    )
                    invalidateAdkSession(targetSessionId)

                    if (isStillActiveSession) {
                        val surfaceIds = if (engine != null) {
                            runCatching { engine!!.processProtocolMessage(payload) }.getOrDefault(emptyList())
                        } else emptyList()
                        syncMapWithA2UI(payload)

                        val agentMsg = TagAlongMessage(
                            id = "msg-style-$now",
                            sender = TagAlongSender.AGENT,
                            text = introText,
                            a2uiPayload = payload,
                            surfaceIds = surfaceIds,
                            timestamp = now
                        )
                        _uiState.update { state ->
                            if (state.sessionId == targetSessionId) {
                                state.copy(messages = state.messages + agentMsg)
                            } else state
                        }
                    }
                } else {
                    val lines = topMatches.joinToString("\n") { detail ->
                        val title = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)
                            ?.ifBlank { "Untitled Mural" } ?: "Untitled Mural"
                        val artist = detail.spot.artists.firstOrNull()?.ifBlank { "Unknown Artist" } ?: "Unknown Artist"
                        "- **$title** by $artist"
                    }
                    val plainHeader = if (matching.size > topMatches.size) {
                        "Showing ${topMatches.size} of ${matching.size} cataloged spots tagged **$style**:"
                    } else {
                        "Found ${matching.size} cataloged spot(s) matching **$style**:"
                    }
                    val feedbackText = "$plainHeader\n$lines"
                    chatRepository.insertMessage(
                        ChatMessage(
                            sessionId = targetSessionId,
                            sender = "agent",
                            text = feedbackText,
                            timestamp = now
                        )
                    )
                    invalidateAdkSession(targetSessionId)

                    if (isStillActiveSession) {
                        val agentMsg = TagAlongMessage(
                            id = "msg-style-$now",
                            sender = TagAlongSender.AGENT,
                            text = feedbackText,
                            timestamp = now
                        )
                        _uiState.update { state ->
                            if (state.sessionId == targetSessionId) {
                                state.copy(messages = state.messages + agentMsg)
                            } else state
                        }
                    }
                }
                return@launch
            }

            if (resolveRunner() != null) {
                if (_uiState.value.sessionId == targetSessionId) {
                    forwardClientEventToRunner(
                        eventName = action.name,
                        surfaceId = action.surfaceId,
                        context = action.context
                    )
                }
            } else {
                val emptyText = "No cataloged spots found matching style '$style' yet."
                val now = epochMillis()
                chatRepository.insertMessage(
                    ChatMessage(
                        sessionId = targetSessionId,
                        sender = "agent",
                        text = emptyText,
                        timestamp = now
                    )
                )
                if (_uiState.value.sessionId == targetSessionId) {
                    val agentMsg = TagAlongMessage(
                        id = "msg-$now",
                        sender = TagAlongSender.AGENT,
                        text = emptyText,
                        timestamp = now
                    )
                    _uiState.update { state ->
                        if (state.sessionId == targetSessionId) {
                            state.copy(messages = state.messages + agentMsg)
                        } else state
                    }
                }
            }
        }
    }

    private suspend fun invalidateAdkSession(sessionId: String) {
        val runnersToClean = buildSet {
            usedRunnersBySession.remove(sessionId)?.let { addAll(it) }
            resolveRunner()?.let { add(it) }
        }
        runnersToClean.forEach { activeRunner ->
            runCatching {
                activeRunner.sessionService.deleteSession(
                    SessionKey(
                        appName = activeRunner.appName,
                        userId = ADK_USER_ID,
                        id = sessionId
                    )
                )
            }
        }
    }

    private fun buildStyleFilterA2uiPayload(surfaceId: String, spots: List<SpotDetails>): String {
        val spotComponents = spots.mapIndexed { idx, detail ->
            val componentId = if (spots.size == 1) "root" else "style_spot_$idx"
            val title = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)
                ?.ifBlank { "Untitled Mural" } ?: "Untitled Mural"
            val artist = detail.spot.artists.firstOrNull()?.ifBlank { "Unknown Artist" } ?: "Unknown Artist"
            val primaryImage = detail.images.firstOrNull { it.isMain } ?: detail.images.firstOrNull()
            val imageUrl = primaryImage?.let { img ->
                img.displayThumbnailPath.ifBlank { img.displayImagePath }
            } ?: ""
            val isSavedLocally = detail.spot.id > 0L && detail.spot.effectiveOrigin != SpotOrigin.PUBLIC_CACHE

            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(componentId),
                    "type" to JsonPrimitive("SpotCard"),
                    "properties" to JsonObject(
                        mapOf(
                            "spotId" to JsonPrimitive(detail.spot.uuid),
                            "title" to JsonPrimitive(title),
                            "artist" to JsonPrimitive(artist),
                            "imageUrl" to JsonPrimitive(imageUrl),
                            "tags" to JsonArray(detail.spot.tags.map { JsonPrimitive(it) }),
                            "latitude" to JsonPrimitive(detail.spot.latitude),
                            "longitude" to JsonPrimitive(detail.spot.longitude),
                            "isStarred" to JsonPrimitive(detail.spot.isStarred),
                            "isSaved" to JsonPrimitive(isSavedLocally)
                        )
                    )
                )
            )
        }

        val components = if (spots.size == 1) {
            spotComponents
        } else {
            val childIds = spots.indices.map { JsonPrimitive("style_spot_$it") }
            val rootColumn = JsonObject(
                mapOf(
                    "id" to JsonPrimitive("root"),
                    "type" to JsonPrimitive("Column"),
                    "properties" to JsonObject(
                        mapOf("children" to JsonArray(childIds))
                    )
                )
            )
            listOf(rootColumn) + spotComponents
        }

        val envelopes = JsonArray(
            listOf(
                JsonObject(
                    mapOf(
                        "version" to JsonPrimitive("v0.9"),
                        "createSurface" to JsonObject(
                            mapOf(
                                "surfaceId" to JsonPrimitive(surfaceId),
                                "catalogId" to JsonPrimitive("net.maiatoday.tagspotter.hybrid")
                            )
                        )
                    )
                ),
                JsonObject(
                    mapOf(
                        "version" to JsonPrimitive("v0.9"),
                        "updateComponents" to JsonObject(
                            mapOf(
                                "surfaceId" to JsonPrimitive(surfaceId),
                                "components" to JsonArray(components)
                            )
                        )
                    )
                )
            )
        )
        return envelopes.toString()
    }

    private fun appendLocalAgentFeedback(text: String) {
        val now = epochMillis()
        val agentMsg = TagAlongMessage(
            id = "msg-$now",
            sender = TagAlongSender.AGENT,
            text = text,
            timestamp = now
        )
        _uiState.update { it.copy(messages = it.messages + agentMsg) }
        viewModelScope.launch {
            chatRepository.insertMessage(
                ChatMessage(
                    sessionId = _uiState.value.sessionId,
                    sender = "agent",
                    text = text,
                    timestamp = now
                )
            )
        }
    }

    private fun forwardClientEventToRunner(
        eventName: String,
        surfaceId: String?,
        context: Map<String, Any?>
    ) {
        val activeRunner = resolveRunner() ?: return

        val payloadJson = JsonObject(
            buildMap {
                put("name", JsonPrimitive(eventName))
                if (!surfaceId.isNullOrBlank()) {
                    put("surfaceId", JsonPrimitive(surfaceId))
                }
                put("context", context.toJsonElement())
            }
        ).toString()

        val currentSessionId = _uiState.value.sessionId
        _uiState.update { it.copy(isGenerating = true, isOffline = false, offlineMessage = null) }

        viewModelScope.launch {
            val persistedMessages = chatRepository.getMessagesListForSession(currentSessionId)
            ensureAndSeedAdkSession(activeRunner, currentSessionId, persistedMessages)

            var accumulated = ""
            var receivedPartials = false
            var lastProcessedPayload: String? = null
            var lastSurfaceIds: List<String> = emptyList()
            try {
                val content = Content(
                    role = "user",
                    parts = listOf(Part(text = "[A2UI ClientEvent] $payloadJson"))
                )

                activeRunner.runAsync(
                    ADK_USER_ID,
                    currentSessionId,
                    "inv-evt-${epochMillis()}",
                    content,
                    emptyMap()
                ).collect { event ->
                    if (event.author == "user") return@collect
                    if (event.functionCalls().isNotEmpty() || event.functionResponses().isNotEmpty()) {
                        return@collect
                    }

                    val chunk = event.content?.parts?.mapNotNull { it.text }?.joinToString("") ?: ""
                    if (chunk.isEmpty()) return@collect

                    if (event.partial) {
                        accumulated += chunk
                        receivedPartials = true
                    } else {
                        if (receivedPartials) {
                            accumulated = chunk
                            receivedPartials = false
                        } else if (chunk != accumulated) {
                            accumulated = if (accumulated.isEmpty()) chunk else "$accumulated\n$chunk"
                        }
                    }

                    val (_, a2uiPayload) = extractTextAndA2UIPayload(accumulated)
                    if (!a2uiPayload.isNullOrBlank() && a2uiPayload != lastProcessedPayload) {
                        lastProcessedPayload = a2uiPayload
                        lastSurfaceIds = if (engine != null) {
                            runCatching { engine!!.processProtocolMessage(a2uiPayload) }.getOrDefault(emptyList())
                        } else emptyList()
                        syncMapWithA2UI(a2uiPayload)
                    }
                }

                val (finalProse, finalPayload) = extractTextAndA2UIPayload(accumulated)
                val finalSurfaceIds = if (!finalPayload.isNullOrBlank() && finalPayload != lastProcessedPayload && engine != null) {
                    runCatching { engine!!.processProtocolMessage(finalPayload) }.getOrDefault(emptyList())
                } else {
                    lastSurfaceIds
                }
                if (!finalPayload.isNullOrBlank() && finalPayload != lastProcessedPayload) {
                    syncMapWithA2UI(finalPayload)
                }

                val existingSurfaceIds = _uiState.value.messages.flatMap { it.surfaceIds }.toSet()
                val newSurfaceIds = finalSurfaceIds.filter { it !in existingSurfaceIds }

                if (finalProse.isNotBlank() || newSurfaceIds.isNotEmpty()) {
                    val now = epochMillis()
                    val agentMsg = TagAlongMessage(
                        id = "agent-evt-$now",
                        sender = TagAlongSender.AGENT,
                        text = finalProse.ifBlank { null },
                        a2uiPayload = if (newSurfaceIds.isNotEmpty()) finalPayload else null,
                        surfaceIds = newSurfaceIds,
                        timestamp = now
                    )
                    _uiState.update { state -> state.copy(messages = state.messages + agentMsg) }
                    chatRepository.insertMessage(
                        ChatMessage(
                            sessionId = _uiState.value.sessionId,
                            sender = "agent",
                            text = finalProse,
                            a2uiPayloadJson = if (newSurfaceIds.isNotEmpty()) finalPayload else null,
                            timestamp = now
                        )
                    )
                }
            } catch (e: Exception) {
                val errorMsg = "⚠️ Unable to process action (${e.message ?: "network error"})."
                appendLocalAgentFeedback(errorMsg)
            } finally {
                _uiState.update { it.copy(isGenerating = false) }
            }
        }
    }

    private fun Any?.toJsonElement(): JsonElement = when (this) {
        null -> JsonNull
        is JsonElement -> this
        is Boolean -> JsonPrimitive(this)
        is Number -> JsonPrimitive(this)
        is String -> JsonPrimitive(this)
        is Map<*, *> -> JsonObject(entries.associate { (k, v) -> k.toString() to v.toJsonElement() })
        is Iterable<*> -> JsonArray(map { it.toJsonElement() })
        else -> JsonPrimitive(toString())
    }

    private fun isA2uiEnvelopeObject(obj: JsonObject): Boolean =
        obj["createSurface"] is JsonObject ||
            obj["updateComponents"] is JsonObject ||
            obj["updateDataModel"] is JsonObject ||
            obj["deleteSurface"] is JsonObject

    private fun isRecognizedA2uiEnvelope(candidate: String): Boolean {
        val parsed = runCatching {
            lenientJson.parseToJsonElement(candidate)
        }.getOrNull() ?: return false
        return when (parsed) {
            is JsonObject -> isA2uiEnvelopeObject(parsed)
            is JsonArray -> parsed.isNotEmpty() && parsed.all { it is JsonObject && isA2uiEnvelopeObject(it) }
            else -> false
        }
    }

    private fun findTrailingJsonStart(text: String): Int {
        val closeChar = text.lastOrNull() ?: return -1
        val openChar = when (closeChar) {
            '}' -> '{'
            ']' -> '['
            else -> return -1
        }
        var depth = 0
        var inString = false
        var i = text.lastIndex
        while (i >= 0) {
            val ch = text[i]
            if (ch == '"') {
                var backslashes = 0
                var j = i - 1
                while (j >= 0 && text[j] == '\\') {
                    backslashes++
                    j--
                }
                if (backslashes % 2 == 0) {
                    inString = !inString
                }
            } else if (!inString) {
                if (ch == closeChar) {
                    depth++
                } else if (ch == openChar) {
                    depth--
                    if (depth == 0) {
                        return i
                    }
                }
            }
            i--
        }
        return -1
    }

    private fun stripPlainModeA2uiFences(text: String): String {
        val lines = text.split("\n")
        val output = mutableListOf<String>()
        var inFence = false
        var fenceChar = '`'
        var fenceLen = 0
        var fenceLang = ""
        val fenceBuffer = mutableListOf<String>()

        for (line in lines) {
            val trimmed = line.trimStart()
            if (!inFence) {
                val firstChar = trimmed.firstOrNull()
                if (firstChar == '`' || firstChar == '~') {
                    var count = 0
                    while (count < trimmed.length && trimmed[count] == firstChar) count++
                    val info = trimmed.substring(count).trim()
                    val validOpener = count >= 3 && (firstChar != '`' || !info.contains('`'))
                    if (validOpener) {
                        inFence = true
                        fenceChar = firstChar
                        fenceLen = count
                        fenceLang = info.substringBefore(' ').trim()
                        fenceBuffer.clear()
                        fenceBuffer.add(line)
                        continue
                    }
                }
                output.add(line)
            } else {
                var closeCount = 0
                while (closeCount < trimmed.length && trimmed[closeCount] == fenceChar) closeCount++
                val isClosingFence = closeCount >= fenceLen && trimmed.substring(closeCount).isBlank()
                if (isClosingFence) {
                    val body = fenceBuffer.drop(1).joinToString("\n").trim()
                    val isJsonContainer = (body.startsWith("{") && body.endsWith("}")) ||
                        (body.startsWith("[") && body.endsWith("]"))
                    val isA2ui = fenceLang.equals("a2ui", ignoreCase = true) ||
                        (isJsonContainer && isRecognizedA2uiEnvelope(body))
                    if (!isA2ui) {
                        output.addAll(fenceBuffer)
                        output.add(line)
                    }
                    inFence = false
                    fenceBuffer.clear()
                } else {
                    fenceBuffer.add(line)
                }
            }
        }

        if (inFence && !fenceLang.equals("a2ui", ignoreCase = true)) {
            output.addAll(fenceBuffer)
        }

        return output.joinToString("\n").trim()
    }

    private fun extractTextAndA2UIPayload(
        fullText: String,
        requireRecognizedA2ui: Boolean = false
    ): Pair<String, String?> {
        val trimmed = fullText.trim()
        if (trimmed.isEmpty()) return Pair("", null)

        if (requireRecognizedA2ui) {
            val withoutA2uiFences = stripPlainModeA2uiFences(trimmed)

            val trailingStart = findTrailingJsonStart(withoutA2uiFences)
            if (trailingStart >= 0) {
                val candidate = withoutA2uiFences.substring(trailingStart).trim()
                if (isRecognizedA2uiEnvelope(candidate)) {
                    return Pair(withoutA2uiFences.substring(0, trailingStart).trim(), null)
                }
            }
            return Pair(withoutA2uiFences, null)
        }

        val fenceRegex = Regex("```(json|a2ui)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val match = fenceRegex.find(trimmed)
        if (match != null) {
            val jsonCandidate = match.groupValues[2].trim()
            if ((jsonCandidate.startsWith("{") && jsonCandidate.endsWith("}")) ||
                (jsonCandidate.startsWith("[") && jsonCandidate.endsWith("]"))
            ) {
                val prose = trimmed.removeRange(match.range).trim()
                return Pair(prose, jsonCandidate)
            }
        }

        val firstBrace = trimmed.indexOf('{')
        val firstBracket = trimmed.indexOf('[')
        val startIdx = when {
            firstBrace >= 0 && firstBracket >= 0 -> minOf(firstBrace, firstBracket)
            firstBrace >= 0 -> firstBrace
            firstBracket >= 0 -> firstBracket
            else -> -1
        }

        if (startIdx >= 0) {
            val candidate = trimmed.substring(startIdx).trim()
            if ((candidate.startsWith("{") && candidate.endsWith("}")) ||
                (candidate.startsWith("[") && candidate.endsWith("]"))
            ) {
                if (candidate.contains("\"type\"") || candidate.contains("\"component\"") ||
                    isRecognizedA2uiEnvelope(candidate) || candidate.contains("\"version\"")
                ) {
                    val prose = trimmed.substring(0, startIdx).trim()
                    return Pair(prose, candidate)
                }
            }
        }

        return Pair(trimmed, null)
    }

    private fun syncMapWithA2UI(a2uiJson: String) {
        try {
            val json = Json { ignoreUnknownKeys = true; isLenient = true }
            val root = json.parseToJsonElement(a2uiJson)

            val components = mutableListOf<JsonObject>()
            val dataModel = mutableMapOf<String, JsonElement>()

            fun collectDataAndComponents(element: JsonElement) {
                when (element) {
                    is JsonArray -> element.forEach { collectDataAndComponents(it) }
                    is JsonObject -> {
                        if (element.containsKey("updateDataModel")) {
                            val udm = element["updateDataModel"]?.jsonObject
                            if (udm != null) {
                                val basePath = udm["path"]?.jsonPrimitive?.contentOrNull ?: ""
                                val value = udm["value"]
                                if (value is JsonObject) {
                                    for ((k, v) in value) {
                                        dataModel["$basePath/$k"] = v
                                        dataModel["/$k"] = v
                                        dataModel[k] = v
                                    }
                                } else if (value != null) {
                                    dataModel[basePath] = value
                                    dataModel[basePath.removePrefix("/")] = value
                                }
                            }
                        }
                        if (element.containsKey("updateComponents")) {
                            val uc = element["updateComponents"]?.jsonObject
                            uc?.get("components")?.jsonArray?.forEach { collectDataAndComponents(it) }
                        } else if (element.containsKey("components") && element["components"] is JsonArray) {
                            element["components"]?.jsonArray?.forEach { collectDataAndComponents(it) }
                        } else if (element.containsKey("type") || element.containsKey("component")) {
                            components.add(element)
                        }
                    }
                    else -> {}
                }
            }

            collectDataAndComponents(root)

            fun resolveString(prop: JsonElement?): String? {
                if (prop == null) return null
                if (prop is JsonPrimitive && prop.isString) return prop.contentOrNull
                if (prop is JsonObject) {
                    val path = prop["path"]?.jsonPrimitive?.contentOrNull
                    if (path != null) {
                        val resolved = dataModel[path] ?: dataModel[path.removePrefix("/")] ?: dataModel[path.substringAfterLast("/")]
                        if (resolved is JsonPrimitive && resolved.isString) {
                            return resolved.contentOrNull
                        }
                    }
                    val literal = prop["literalString"]?.jsonPrimitive?.contentOrNull
                    if (literal != null) return literal
                }
                return null
            }

            fun resolveBoolean(prop: JsonElement?): Boolean {
                if (prop == null) return false
                if (prop is JsonPrimitive) return prop.booleanOrNull ?: false
                if (prop is JsonObject) {
                    val path = prop["path"]?.jsonPrimitive?.contentOrNull
                    if (path != null) {
                        val resolved = dataModel[path] ?: dataModel[path.removePrefix("/")] ?: dataModel[path.substringAfterLast("/")]
                        if (resolved is JsonPrimitive) {
                            return resolved.booleanOrNull ?: false
                        }
                    }
                }
                return false
            }

            for (comp in components) {
                val type = comp["type"]?.jsonPrimitive?.contentOrNull
                    ?: comp["component"]?.jsonPrimitive?.contentOrNull
                    ?: continue
                val props = comp["properties"]?.jsonObject ?: comp

                when {
                    type.equals("SpotCard", ignoreCase = true) || type.equals("NeonSpotCard", ignoreCase = true) -> {
                        val lat = props["latitude"]?.jsonPrimitive?.doubleOrNull
                        val lon = props["longitude"]?.jsonPrimitive?.doubleOrNull
                        val title = resolveString(props["title"]) ?: "Mural Spot"
                        val isStarred = resolveBoolean(props["isStarred"])

                        if (lat != null && lon != null) {
                            _uiState.update { state ->
                                val markers = state.mapMarkers.toMutableList()
                                val existingIndex = markers.indexOfFirst { it.latitude == lat && it.longitude == lon }
                                if (existingIndex >= 0) {
                                    markers[existingIndex] = markers[existingIndex].copy(
                                        title = title,
                                        isStarred = isStarred
                                    )
                                } else {
                                    markers.add(
                                        MapMarker(
                                            id = (markers.size + 1).toLong(),
                                            latitude = lat,
                                            longitude = lon,
                                            category = "Mural",
                                            status = "Public",
                                            title = title,
                                            isStarred = isStarred,
                                            onClick = {}
                                        )
                                    )
                                }
                                state.copy(
                                    mapCenterLat = lat,
                                    mapCenterLng = lon,
                                    hasExplicitMapFocus = true,
                                    focusedTitle = title,
                                    mapMarkers = markers
                                )
                            }
                        }
                    }

                    type.equals("TourCard", ignoreCase = true) || type.equals("NeonTourCard", ignoreCase = true) -> {
                        val tourTitle = resolveString(props["tourTitle"]) ?: "Street Art Tour"
                        val waypoints: JsonArray = props["waypoints"]?.jsonArray ?: JsonArray(emptyList<JsonElement>())

                        if (waypoints.isNotEmpty()) {
                            val firstWp = waypoints.first().jsonObject
                            val firstLat = firstWp["latitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                            val firstLon = firstWp["longitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                            val firstTitle = resolveString(firstWp["title"]) ?: "Stop #1"

                            _uiState.update { state ->
                                val markers = state.mapMarkers.toMutableList()
                                waypoints.forEachIndexed { idx, wpElem ->
                                    val wp = wpElem.jsonObject
                                    val wpLat = wp["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@forEachIndexed
                                    val wpLon = wp["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@forEachIndexed
                                    val wpTitle = resolveString(wp["title"]) ?: "Stop #${idx + 1}"
                                    val completed = wp["completed"]?.jsonPrimitive?.booleanOrNull ?: false

                                    val existingIndex = markers.indexOfFirst { it.latitude == wpLat && it.longitude == wpLon }
                                    if (existingIndex >= 0) {
                                        markers[existingIndex] = markers[existingIndex].copy(
                                            title = wpTitle,
                                            category = "Tour Stop #${idx + 1}",
                                            status = if (completed) "Completed" else "Upcoming"
                                        )
                                    } else {
                                        markers.add(
                                            MapMarker(
                                                id = (markers.size + 1).toLong(),
                                                latitude = wpLat,
                                                longitude = wpLon,
                                                category = "Tour Stop #${idx + 1}",
                                                status = if (completed) "Completed" else "Upcoming",
                                                title = wpTitle,
                                                onClick = {}
                                            )
                                        )
                                    }
                                }
                                state.copy(
                                    mapCenterLat = if (firstLat != 0.0) firstLat else state.mapCenterLat,
                                    mapCenterLng = if (firstLon != 0.0) firstLon else state.mapCenterLng,
                                    hasExplicitMapFocus = (firstLat != 0.0 || firstLon != 0.0) || state.hasExplicitMapFocus,
                                    focusedTitle = "$tourTitle (Stop #1: $firstTitle)",
                                    mapMarkers = markers
                                )
                            }
                        }
                    }

                    type.equals("MapPinOverlayWidget", ignoreCase = true) ||
                    type.equals("NeonMapPinOverlayWidget", ignoreCase = true) ||
                    type.equals("MapPinOverlay", ignoreCase = true) -> {
                        val centerLat = props["centerLatitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                        val centerLon = props["centerLongitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                        val zoom = props["zoomLevel"]?.jsonPrimitive?.doubleOrNull ?: 14.0
                        val overlayTitle = props["title"]?.jsonPrimitive?.contentOrNull ?: "Art Map Overlay"
                        val pins: JsonArray = props["pins"]?.jsonArray ?: JsonArray(emptyList<JsonElement>())

                        _uiState.update { state ->
                            val markers = state.mapMarkers.toMutableList()
                            pins.forEach { pinElem ->
                                val pin = pinElem.jsonObject
                                val pLat = pin["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@forEach
                                val pLon = pin["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@forEach
                                val pTitle = pin["title"]?.jsonPrimitive?.contentOrNull ?: "Art Pin"
                                val pCat = pin["category"]?.jsonPrimitive?.contentOrNull ?: "Art"

                                val existingIndex = markers.indexOfFirst { it.latitude == pLat && it.longitude == pLon }
                                if (existingIndex >= 0) {
                                    markers[existingIndex] = markers[existingIndex].copy(
                                        title = pTitle,
                                        category = pCat
                                    )
                                } else {
                                    markers.add(
                                        MapMarker(
                                            id = (markers.size + 1).toLong(),
                                            latitude = pLat,
                                            longitude = pLon,
                                            category = pCat,
                                            status = "Active",
                                            title = pTitle,
                                            onClick = {}
                                        )
                                    )
                                }
                            }
                            state.copy(
                                mapCenterLat = if (centerLat != 0.0) centerLat else state.mapCenterLat,
                                mapCenterLng = if (centerLon != 0.0) centerLon else state.mapCenterLng,
                                hasExplicitMapFocus = (centerLat != 0.0 || centerLon != 0.0) || state.hasExplicitMapFocus,
                                mapZoom = zoom,
                                focusedTitle = overlayTitle,
                                mapMarkers = markers
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun resolveGoogleMapsRouteUrl(
        explicitUrl: String?,
        waypoints: List<RouteWaypoint>
    ): String? {
        val trimmedUrl = explicitUrl?.trim()
        if (!trimmedUrl.isNullOrEmpty() && GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl(trimmedUrl)) {
            return trimmedUrl
        }
        return GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(waypoints)
    }

    private fun ChatMessage.toUiMessage(targetEngine: A2UIRendererEngine? = engine): TagAlongMessage {
        val payload = a2uiPayloadJson
        val surfaceIds = if (!payload.isNullOrBlank() && targetEngine != null) {
            try {
                targetEngine.processProtocolMessage(payload)
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()

        return TagAlongMessage(
            id = id.toString(),
            sender = if (sender == "user") TagAlongSender.USER else TagAlongSender.AGENT,
            text = text.ifBlank { null },
            a2uiPayload = a2uiPayloadJson,
            surfaceIds = surfaceIds,
            photoUri = imagePath,
            timestamp = timestamp
        )
    }

    companion object {
        const val ADK_USER_ID = "tagalong-user"
        const val DEFAULT_SESSION_ID = "session-default"
        const val RECENT_SESSION_MAX_AGE_MILLIS = 7L * 24L * 60L * 60L * 1000L
        private const val MAX_STYLE_FILTER_RESULTS = 5
        private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }
        private val lastRunnerBySession = mutableMapOf<String, Runner>()
        private val usedRunnersBySession = mutableMapOf<String, MutableSet<Runner>>()
        private const val LEGACY_WELCOME_TEXT =
            "Hey! I'm **TagAlong**, your Street Art Companion. Ask me for nearby murals, generate a curated walking tour, test your graffiti style knowledge, or select a mock card below!"
        private const val DEFAULT_WELCOME_TEXT =
            "Hey! I'm **TagAlong**, your Street Art Companion. Ask me about nearby murals, walking tours, or street art styles."
        private val WELCOME_TEXTS = setOf(DEFAULT_WELCOME_TEXT, LEGACY_WELCOME_TEXT)
    }
}
