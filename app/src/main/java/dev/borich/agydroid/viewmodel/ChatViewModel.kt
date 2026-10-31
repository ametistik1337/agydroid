package dev.borich.agydroid.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.buffer.BufferManager
import dev.borich.agydroid.daemon.AgyAccountManager
import dev.borich.agydroid.daemon.AgyProcessManager
import dev.borich.agydroid.daemon.AgyProcessManager.Companion.EVENT_PATCHED_OK
import dev.borich.agydroid.daemon.AgyProcessManager.Companion.EVENT_PATCHING
import dev.borich.agydroid.daemon.AgyProcessManager.Companion.EVENT_PATCH_FAIL
import dev.borich.agydroid.daemon.SessionRepository
import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.GoogleAccount
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.ModelOption
import dev.borich.agydroid.model.SessionSearchResult
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import dev.borich.agydroid.model.isModelSelected
import dev.borich.agydroid.service.AgyDaemonService
import dev.borich.agydroid.settings.AppLanguage
import dev.borich.agydroid.settings.AppSettings
import dev.borich.agydroid.settings.AppTheme
import dev.borich.agydroid.settings.SettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatUiState(
    val sessions: List<AgentSession> = emptyList(),
    val currentSessionId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isStreaming: Boolean = false,
    val isRootGranted: Boolean = false,
    val isBinaryFound: Boolean = false,
    val binaryVersion: String = "",
    val availableModels: List<ModelOption> = AgyProcessManager.FALLBACK_MODELS,
    val selectedModel: String = "gemini-3.8-flash-medium",
    val selectedEffort: EffortLevel = EffortLevel.MEDIUM,
    val errorBanner: String? = null,
    val patchingBanner: String? = null,
    val accounts: List<GoogleAccount> = emptyList(),
    val activeAccountEmail: String? = null,
    val accountBanner: String? = null,
    val isWaitingForOAuth: Boolean = false,
    val oauthErrorMessage: String? = null,
    val pendingAttachments: List<BufferItem> = emptyList(),
    val previewBufferItem: BufferItem? = null,
    val searchQuery: String = "",
    val searchResults: List<SessionSearchResult> = emptyList(),
    val isSearching: Boolean = false,
    val targetScrollMessageId: String? = null,
    val highlightedMessageId: String? = null
)

class ChatViewModel @JvmOverloads constructor(
    application: Application,
    private val accountManager: AgyAccountManager = AgyAccountManager(),
    private val processManager: AgyProcessManager = AgyProcessManager(accountManager),
    private val sessionRepository: SessionRepository = SessionRepository(application)
) : AndroidViewModel(application) {

    val bufferManager: BufferManager = BufferManager(application)
    val settingsManager: SettingsManager = (application as? AgyApplication)?.settingsManager ?: SettingsManager(application)
    val settings: StateFlow<AppSettings> = settingsManager.settingsState

    fun setTheme(theme: AppTheme) = settingsManager.setTheme(theme)
    fun setDynamicColor(enabled: Boolean) = settingsManager.setDynamicColor(enabled)
    fun setLanguage(language: AppLanguage) = settingsManager.setLanguage(language)
    fun setNotifyOnCompletion(enabled: Boolean) = settingsManager.setNotifyOnCompletion(enabled)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            loadSessions()
            checkSystemStatus()
        }
    }

    private suspend fun loadSessions() {
        val savedSessions = sessionRepository.listSessions()
        if (savedSessions.isNotEmpty()) {
            val activeSession = savedSessions.first()
            val messages = sessionRepository.getMessages(activeSession.id)
            val isModelValid = AgyProcessManager.FALLBACK_MODELS.any { isModelSelected(it.id, activeSession.model) }
            val effectiveModel = if (isModelValid) activeSession.model else "gemini-3.8-flash-${activeSession.effort.flagValue}"
            _uiState.update {
                it.copy(
                    sessions = savedSessions,
                    currentSessionId = activeSession.id,
                    selectedModel = effectiveModel,
                    selectedEffort = activeSession.effort,
                    messages = messages
                )
            }
        } else {
            val initialSession = AgentSession(
                title = "Новый чат",
                model = _uiState.value.selectedModel,
                effort = _uiState.value.selectedEffort
            )
            sessionRepository.saveSession(initialSession, emptyList())
            _uiState.update {
                it.copy(
                    sessions = listOf(initialSession),
                    currentSessionId = initialSession.id,
                    messages = emptyList()
                )
            }
        }
    }

    fun checkSystemStatus() {
        viewModelScope.launch {
            val root = processManager.checkRootAvailable()
            val binary = processManager.checkBinaryExists()
            val ver = if (binary) processManager.getBinaryVersion() else "Не найден"
            val models = if (binary) processManager.fetchAvailableModels() else AgyProcessManager.FALLBACK_MODELS
            val defaultModel = "gemini-3.8-flash-${_uiState.value.selectedEffort.flagValue}"

            // Pre-check patch state; apply if UNPATCHED (silent)
            if (binary && root) {
                processManager.ensureBinaryPatched()
            }

            var accounts = accountManager.getAccounts()
            var activeEmail = accountManager.getActiveEmail()
            if (activeEmail.isNullOrBlank() || accounts.isEmpty()) {
                val preseeded = accountManager.preseedDefaultAccount()
                if (preseeded != null) {
                    activeEmail = preseeded.email
                    accounts = accountManager.getAccounts()
                }
            }

            _uiState.update {
                val isModelValid = models.any { m -> isModelSelected(m.id, it.selectedModel) }
                it.copy(
                    isRootGranted = root,
                    isBinaryFound = binary,
                    binaryVersion = ver,
                    availableModels = models,
                    selectedModel = if (isModelValid) it.selectedModel else defaultModel,
                    accounts = accounts,
                    activeAccountEmail = activeEmail
                )
            }
        }
    }

    fun refreshAccounts() {
        viewModelScope.launch {
            val accounts = accountManager.getAccounts()
            val activeEmail = accountManager.getActiveEmail()
            _uiState.update {
                it.copy(
                    accounts = accounts,
                    activeAccountEmail = activeEmail
                )
            }
            if (!activeEmail.isNullOrBlank()) {
                val quota = processManager.retrieveUserQuota()
                val geminiVal = quota.first.removeSuffix("%").trim().toIntOrNull()
                val otherVal = quota.second.removeSuffix("%").trim().toIntOrNull()
                if ((geminiVal != null && geminiVal <= 1) || (otherVal != null && otherVal <= 1)) {
                    val next = accountManager.switchToNextAccount()
                    if (next != null) {
                        val updatedAccounts = accountManager.getAccounts()
                        _uiState.update {
                            it.copy(
                                accounts = updatedAccounts,
                                activeAccountEmail = next.email,
                                accountBanner = "Лимит $activeEmail исчерпан (<=1%). Переключено на ${next.email}"
                            )
                        }
                    }
                } else {
                    val updatedAccounts = accountManager.getAccounts()
                    _uiState.update { it.copy(accounts = updatedAccounts) }
                }
            }
        }
    }

    private suspend fun checkAndRotateIfQuotaDepleted(modelId: String): Boolean {
        val activeEmail = accountManager.getActiveEmail() ?: return false
        val quota = processManager.retrieveUserQuota()
        val isGemini = modelId.lowercase().contains("gemini")
        val relevantQuota = if (isGemini) quota.first else quota.second

        val quotaVal = relevantQuota.removeSuffix("%").trim().toIntOrNull()
        if (quotaVal != null && quotaVal <= 1) {
            Log.w("ChatViewModel", "Quota depleted for $activeEmail ($relevantQuota <= 1%), auto-switching account...")
            val next = accountManager.switchToNextAccount()
            if (next != null) {
                val accounts = accountManager.getAccounts()
                _uiState.update {
                    it.copy(
                        accounts = accounts,
                        activeAccountEmail = next.email,
                        accountBanner = "Лимит $activeEmail исчерпан ($relevantQuota). Переключено на ${next.email}"
                    )
                }
                return true
            }
        }
        return false
    }

    fun switchAccount(email: String) {
        viewModelScope.launch {
            val success = accountManager.switchAccount(email)
            if (success) {
                val accounts = accountManager.getAccounts()
                _uiState.update {
                    it.copy(
                        accounts = accounts,
                        activeAccountEmail = email,
                        accountBanner = "Активный аккаунт переключен на $email",
                        errorBanner = null
                    )
                }
            } else {
                _uiState.update {
                    it.copy(errorBanner = "Не удалось переключить аккаунт на $email")
                }
            }
        }
    }

    fun addAccount(email: String, credentialsJson: String?, setAsActive: Boolean = true) {
        viewModelScope.launch {
            val result = accountManager.addAccount(email, credentialsJson, setAsActive)
            result.onSuccess { account ->
                val accounts = accountManager.getAccounts()
                val activeEmail = accountManager.getActiveEmail()
                _uiState.update {
                    it.copy(
                        accounts = accounts,
                        activeAccountEmail = activeEmail,
                        accountBanner = "Аккаунт ${account.email} успешно добавлен",
                        errorBanner = null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(errorBanner = "Не удалось добавить аккаунт: ${err.message}")
                }
            }
        }
    }

    fun removeAccount(email: String) {
        viewModelScope.launch {
            val success = accountManager.removeAccount(email)
            if (success) {
                val accounts = accountManager.getAccounts()
                val activeEmail = accountManager.getActiveEmail()
                _uiState.update {
                    it.copy(
                        accounts = accounts,
                        activeAccountEmail = activeEmail,
                        accountBanner = "Аккаунт $email удален",
                        errorBanner = null
                    )
                }
            } else {
                _uiState.update {
                    it.copy(errorBanner = "Не удалось удалить аккаунт $email")
                }
            }
        }
    }

    fun dismissAccountBanner() {
        _uiState.update { it.copy(accountBanner = null) }
    }

    var activeOAuthSession: AgyAccountManager.OAuthSession? = null
        private set
    private var oAuthJob: Job? = null

    fun startOAuthLogin(onBrowserLaunch: (String) -> Unit) {
        oAuthJob?.cancel()
        activeOAuthSession?.cancel()

        val session = accountManager.createLoopbackAuthSession()
        activeOAuthSession = session

        _uiState.update {
            it.copy(
                isWaitingForOAuth = true,
                oauthErrorMessage = null
            )
        }

        try {
            onBrowserLaunch(session.authUrl)
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isWaitingForOAuth = false,
                    oauthErrorMessage = "Не удалось открыть браузер: ${e.message}"
                )
            }
            session.cancel()
            activeOAuthSession = null
            return
        }

        oAuthJob = viewModelScope.launch {
            try {
                val result = session.waitForCompletion(setAsActive = true)
                _uiState.update { it.copy(isWaitingForOAuth = false) }
                activeOAuthSession = null

                result.onSuccess { account ->
                    refreshAccounts()
                    _uiState.update {
                        it.copy(
                            accountBanner = "Вход выполнен: ${account.email}",
                            oauthErrorMessage = null
                        )
                    }
                }.onFailure { err ->
                    if (err !is kotlinx.coroutines.CancellationException) {
                        _uiState.update {
                            it.copy(
                                oauthErrorMessage = err.message ?: "Ошибка авторизации Google"
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    _uiState.update {
                        it.copy(
                            isWaitingForOAuth = false,
                            oauthErrorMessage = "Ошибка авторизации: ${e.message}"
                        )
                    }
                }
                activeOAuthSession = null
            }
        }
    }

    fun cancelOAuthLogin() {
        oAuthJob?.cancel()
        oAuthJob = null
        activeOAuthSession?.cancel()
        activeOAuthSession = null
        _uiState.update {
            it.copy(isWaitingForOAuth = false)
        }
    }

    fun confirmManualOAuthCode(codeOrUrl: String, onSuccess: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(oauthErrorMessage = null) }
                val redirect = activeOAuthSession?.redirectUri ?: AgyAccountManager.OAUTH_REDIRECT_URI
                val result = accountManager.exchangeOAuthCodeAndAddAccount(
                    authCodeOrToken = codeOrUrl,
                    redirectUri = redirect,
                    setAsActive = true
                )
                result.onSuccess { account ->
                    cancelOAuthLogin()
                    refreshAccounts()
                    _uiState.update {
                        it.copy(
                            accountBanner = "Вход выполнен: ${account.email}",
                            oauthErrorMessage = null
                        )
                    }
                    onSuccess?.invoke()
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            oauthErrorMessage = err.message ?: "Ошибка авторизации Google"
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        oauthErrorMessage = e.message ?: "Ошибка авторизации"
                    )
                }
            }
        }
    }

    fun selectModel(modelId: String) {
        val mappedEffort = when {
            modelId.contains("high") -> EffortLevel.HIGH
            modelId.contains("medium") || modelId.contains("med") -> EffortLevel.MEDIUM
            modelId.contains("low") -> EffortLevel.LOW
            else -> _uiState.value.selectedEffort
        }
        val targetModel = when {
            modelId.startsWith("gemini-3.8-flash") -> "gemini-3.8-flash-${mappedEffort.flagValue}"
            modelId.startsWith("gemini-3.8-pro") -> "gemini-3.8-pro-${mappedEffort.flagValue}"
            else -> modelId
        }
        _uiState.update { it.copy(selectedModel = targetModel, selectedEffort = mappedEffort) }
        val curId = _uiState.value.currentSessionId ?: return
        val session = _uiState.value.sessions.find { it.id == curId } ?: return
        val updated = session.copy(model = targetModel, effort = mappedEffort, updatedAt = System.currentTimeMillis())
        _uiState.update { state ->
            state.copy(sessions = state.sessions.map { if (it.id == curId) updated else it })
        }
        viewModelScope.launch {
            sessionRepository.updateSessionMetadata(updated)
        }
    }

    fun selectEffort(effort: EffortLevel) {
        val currentModel = _uiState.value.selectedModel
        val targetModel = when {
            currentModel.startsWith("gemini-3.8-flash") -> "gemini-3.8-flash-${effort.flagValue}"
            currentModel.startsWith("gemini-3.8-pro") -> "gemini-3.8-pro-${effort.flagValue}"
            else -> currentModel
        }

        _uiState.update { it.copy(selectedEffort = effort, selectedModel = targetModel) }
        val curId = _uiState.value.currentSessionId ?: return
        val session = _uiState.value.sessions.find { it.id == curId } ?: return
        val updated = session.copy(effort = effort, model = targetModel, updatedAt = System.currentTimeMillis())
        _uiState.update { state ->
            state.copy(sessions = state.sessions.map { if (it.id == curId) updated else it })
        }
        viewModelScope.launch {
            sessionRepository.updateSessionMetadata(updated)
        }
    }

    fun createNewSession() {
        viewModelScope.launch {
            val newSession = AgentSession(
                title = "Новый чат",
                model = _uiState.value.selectedModel,
                effort = _uiState.value.selectedEffort
            )
            sessionRepository.saveSession(newSession, emptyList())
            val sessions = sessionRepository.listSessions()
            _uiState.update {
                it.copy(
                    sessions = sessions,
                    currentSessionId = newSession.id,
                    selectedModel = newSession.model,
                    selectedEffort = newSession.effort,
                    messages = emptyList(),
                    errorBanner = null
                )
            }
        }
    }

    fun switchSession(sessionId: String) {
        if (sessionId == _uiState.value.currentSessionId) return
        viewModelScope.launch {
            val session = _uiState.value.sessions.find { it.id == sessionId } ?: return@launch
            val messages = sessionRepository.getMessages(sessionId)
            _uiState.update {
                it.copy(
                    currentSessionId = sessionId,
                    selectedModel = session.model,
                    selectedEffort = session.effort,
                    messages = messages,
                    errorBanner = null
                )
            }
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            sessionRepository.deleteSession(sessionId)
            val sessions = sessionRepository.listSessions()
            if (sessions.isEmpty()) {
                val fresh = AgentSession(
                    title = "Новый чат",
                    model = _uiState.value.selectedModel,
                    effort = _uiState.value.selectedEffort
                )
                sessionRepository.saveSession(fresh, emptyList())
                _uiState.update {
                    it.copy(
                        sessions = listOf(fresh),
                        currentSessionId = fresh.id,
                        selectedModel = fresh.model,
                        selectedEffort = fresh.effort,
                        messages = emptyList()
                    )
                }
            } else {
                val nextSession = sessions.first()
                val messages = sessionRepository.getMessages(nextSession.id)
                _uiState.update {
                    it.copy(
                        sessions = sessions,
                        currentSessionId = nextSession.id,
                        selectedModel = nextSession.model,
                        selectedEffort = nextSession.effort,
                        messages = messages
                    )
                }
            }
        }
    }

    private var searchJob: Job? = null

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        _uiState.update { it.copy(isSearching = true) }
        searchJob = viewModelScope.launch {
            delay(120)
            val results = sessionRepository.searchSessions(query)
            _uiState.update { it.copy(searchResults = results, isSearching = false) }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _uiState.update { it.copy(searchQuery = "", searchResults = emptyList(), isSearching = false) }
    }

    fun selectSearchResult(result: SessionSearchResult, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            if (result.sessionId != _uiState.value.currentSessionId) {
                val session = _uiState.value.sessions.find { it.id == result.sessionId }
                val messages = sessionRepository.getMessages(result.sessionId)
                _uiState.update {
                    it.copy(
                        currentSessionId = result.sessionId,
                        selectedModel = session?.model ?: it.selectedModel,
                        selectedEffort = session?.effort ?: it.selectedEffort,
                        messages = messages,
                        targetScrollMessageId = result.messageId,
                        highlightedMessageId = result.messageId
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        targetScrollMessageId = result.messageId,
                        highlightedMessageId = result.messageId
                    )
                }
            }
            onComplete()
        }
    }

    fun clearTargetScrollMessage() {
        _uiState.update { it.copy(targetScrollMessageId = null) }
    }

    fun clearHighlightedMessage() {
        _uiState.update { it.copy(highlightedMessageId = null) }
    }

    fun addAttachment(uri: Uri) {
        viewModelScope.launch {
            try {
                val item = bufferManager.saveAttachment(uri)
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + item) }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorBanner = "Не удалось прикрепить файл: ${e.message}") }
            }
        }
    }

    fun addPathAttachment(path: String, onComplete: (() -> Unit)? = null, onError: ((String) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val cleanedPath = path.trim().removePrefix("file://").removeSurrounding("\"").removeSurrounding("'")
                val file = java.io.File(cleanedPath)
                val item = bufferManager.importLocalFile(file)
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + item) }
                onComplete?.invoke()
            } catch (e: Exception) {
                val errorMsg = e.localizedMessage ?: "Не удалось прикрепить файл"
                _uiState.update { it.copy(errorBanner = errorMsg) }
                onError?.invoke(errorMsg)
            }
        }
    }

    fun addBitmapAttachment(bitmap: Bitmap, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val item = bufferManager.saveBitmapAttachment(bitmap)
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + item) }
                onComplete?.invoke()
            } catch (e: Exception) {
                _uiState.update { it.copy(errorBanner = "Не удалось сохранить фото: ${e.message}") }
            }
        }
    }

    fun removePendingAttachment(item: BufferItem) {
        _uiState.update { it.copy(pendingAttachments = it.pendingAttachments.filter { a -> a.id != item.id }) }
    }

    fun clearPendingAttachments() {
        _uiState.update { it.copy(pendingAttachments = emptyList()) }
    }

    fun setPreviewBufferItem(item: BufferItem?) {
        _uiState.update { it.copy(previewBufferItem = item) }
    }

    fun sendMessage(promptText: String, attachments: List<BufferItem> = emptyList()) {
        val prompt = promptText.trim()
        val currentAttachments = if (attachments.isNotEmpty()) attachments else _uiState.value.pendingAttachments
        if ((prompt.isEmpty() && currentAttachments.isEmpty()) || _uiState.value.isStreaming) return

        val currentSessionId = _uiState.value.currentSessionId ?: return
        val currentSession = _uiState.value.sessions.find { it.id == currentSessionId } ?: return

        // Clear pending attachments from input bar
        clearPendingAttachments()

        val userMessage = ChatMessage(
            role = MessageRole.USER,
            content = prompt,
            attachments = currentAttachments
        )
        val assistantMessage = ChatMessage(role = MessageRole.ASSISTANT, isStreaming = true)

        // Build effective prompt string for agent with buffer file context
        val effectivePrompt = buildString {
            if (currentAttachments.isNotEmpty()) {
                appendLine("[Buffer: User attached ${currentAttachments.size} file(s)]")
                currentAttachments.forEach { item ->
                    appendLine("- ${item.name} (Path: ${item.path}, Type: ${item.mimeType}, Size: ${BufferManager.formatFileSize(item.sizeBytes)})")
                }
                appendLine("Files are accessible in the local filesystem. Output files or artifacts can also be written to ${bufferManager.bufferDir.absolutePath}/")
                appendLine()
            }
            if (prompt.isNotEmpty()) {
                append(prompt)
            } else {
                append("Пожалуйста, изучи прикрепленные файлы из буфера.")
            }
        }

        val isNewSession = currentSession.title == "New Session" || currentSession.title == "Новый чат"
        val updatedSession = currentSession.copy(
            updatedAt = System.currentTimeMillis()
        )
        val newMessages = _uiState.value.messages + userMessage + assistantMessage

        _uiState.update {
            it.copy(
                sessions = it.sessions.map { s -> if (s.id == currentSessionId) updatedSession else s },
                messages = newMessages,
                isStreaming = true,
                errorBanner = null
            )
        }

        // Запуск генерации названия чата через специальную модель
        if (isNewSession && effectivePrompt.isNotBlank()) {
            viewModelScope.launch {
                try {
                    val generatedTitle = processManager.generateTitle(effectivePrompt)
                    if (!generatedTitle.isNullOrBlank() && generatedTitle != "Новый чат") {
                        _uiState.update { state ->
                            val updatedSessions = state.sessions.map { s ->
                                if (s.id == currentSessionId) s.copy(title = generatedTitle, updatedAt = System.currentTimeMillis()) else s
                            }
                            state.copy(sessions = updatedSessions)
                        }
                        val finalSess = _uiState.value.sessions.find { it.id == currentSessionId }
                        if (finalSess != null) {
                            sessionRepository.updateSessionMetadata(finalSess)
                        }
                    }
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Failed to generate title via specialized model", e)
                }
            }
        }

        viewModelScope.launch {
            // Проверка лимитов перед отправкой: при <=1% переключать на следующий аккаунт
            checkAndRotateIfQuotaDepleted(_uiState.value.selectedModel)

            // Save immediately after user message
            sessionRepository.saveSession(updatedSession, newMessages)

            try {
                processManager.streamPrompt(
                    prompt = effectivePrompt,
                    attachments = currentAttachments,
                    model = _uiState.value.selectedModel,
                    effort = _uiState.value.selectedEffort,
                    workspace = bufferManager.bufferDir.absolutePath,
                    bufferDir = bufferManager.bufferDir.absolutePath,
                    conversationId = updatedSession.conversationId
                ).collect { envelope ->
                    handleStreamEnvelope(assistantMessage.id, envelope)
                }
            } catch (e: Exception) {
                val errMsg = e.message ?: ""
                val isQuotaErr = errMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                        errMsg.contains("429") ||
                        errMsg.contains("Quota exceeded", ignoreCase = true) ||
                        errMsg.contains("1001") ||
                        errMsg.contains("rate limit", ignoreCase = true) ||
                        errMsg.contains("limit", ignoreCase = true)

                if (isQuotaErr) {
                    val next = accountManager.switchToNextAccount()
                    if (next != null) {
                        val accounts = accountManager.getAccounts()
                        _uiState.update { state ->
                            state.copy(
                                accounts = accounts,
                                activeAccountEmail = next.email,
                                accountBanner = "Лимит исчерпан. Переключено на ${next.email}",
                                errorBanner = null,
                                isStreaming = false
                            )
                        }
                        return@launch
                    }
                }

                _uiState.update { state ->
                    state.copy(
                        errorBanner = "Ошибка выполнения: ${e.message}",
                        isStreaming = false
                    )
                }
            } finally {
                _uiState.update { state ->
                    state.copy(
                        isStreaming = false,
                        messages = state.messages.map { msg ->
                            if (msg.id == assistantMessage.id) {
                                // Final extraction of any generated files / outputs
                                val detected = bufferManager.extractReferencedFiles(msg.content, msg.toolCalls)
                                val allAttachments = (msg.attachments + detected).distinctBy { it.path }
                                msg.copy(isStreaming = false, attachments = allAttachments)
                            } else msg
                        }
                    )
                }
                // Persist finished state with all deltas and detected buffer attachments
                val finalSession = _uiState.value.sessions.find { it.id == currentSessionId } ?: updatedSession
                sessionRepository.saveSession(finalSession, _uiState.value.messages)

                // Send completion notification if enabled
                if (settingsManager.getSettings().notifyOnCompletion) {
                    val finalMsg = _uiState.value.messages.find { it.id == assistantMessage.id }
                    val snippet = finalMsg?.content?.take(150)?.trim()
                    if (!snippet.isNullOrEmpty()) {
                        val title = finalSession.title.ifEmpty { "agydroid" }
                        AgyDaemonService.sendCompletionNotification(
                            context = getApplication(),
                            title = title,
                            message = snippet
                        )
                    }
                }
            }
        }
    }

    private fun handleStreamEnvelope(assistantMsgId: String, envelope: dev.borich.agydroid.model.StreamOutputEnvelope) {
        when (envelope.event) {
            EVENT_PATCHING -> {
                _uiState.update {
                    it.copy(patchingBanner = "Проверка совместимости — применение патча…")
                }
                return
            }
            EVENT_PATCHED_OK -> {
                _uiState.update {
                    it.copy(patchingBanner = "Патч применен — повторная попытка…")
                }
                return
            }
            EVENT_PATCH_FAIL -> {
                _uiState.update {
                    it.copy(
                        patchingBanner = null,
                        errorBanner = "Сбой автопатча. Бинарный файл обновлен или несовместим."
                    )
                }
                return
            }
            "init" -> {
                _uiState.update { it.copy(patchingBanner = null) }
                // Track conversationId from init event
                val initConvId = envelope.conversationId
                if (!initConvId.isNullOrEmpty()) {
                    updateCurrentConversationId(initConvId)
                }
                return
            }
        }

        _uiState.update { state ->
            val updatedMessages = state.messages.map { msg ->
                if (msg.id == assistantMsgId) {
                    var newContent = msg.content
                    var newThinking = msg.thinking
                    var newTools = msg.toolCalls.toMutableList()
                    var newAttachments = msg.attachments

                    when (envelope.event) {
                        "step_update" -> {
                            val step = envelope.stepUpdate ?: return@map msg
                            val stepType = step.stepType ?: ""

                            if (!step.textDelta.isNullOrEmpty()) {
                                newContent += step.textDelta
                            }
                            if (!step.thinkingDelta.isNullOrEmpty()) {
                                newThinking = (newThinking ?: "") + step.thinkingDelta
                            }

                            if (stepType == "tool_call" && !step.toolName.isNullOrEmpty()) {
                                val existingIndex = newTools.indexOfFirst {
                                    it.name == step.toolName && it.status == ToolStatus.RUNNING
                                }
                                if (existingIndex >= 0) {
                                    val existing = newTools[existingIndex]
                                    newTools[existingIndex] = existing.copy(
                                        output = (existing.output ?: "") + (step.toolOutput ?: ""),
                                        status = if (step.state == "DONE") ToolStatus.COMPLETED else ToolStatus.RUNNING,
                                        toolSummary = step.toolSummary ?: existing.toolSummary
                                    )
                                } else {
                                    newTools.add(
                                        ToolCallInfo(
                                            name = step.toolName,
                                            arguments = step.toolArgs ?: "",
                                            output = step.toolOutput,
                                            status = ToolStatus.RUNNING,
                                            toolSummary = step.toolSummary
                                        )
                                    )
                                }
                            }
                        }

                        "result" -> {
                            val result = envelope.result
                            if (result?.status == "ERROR" && !result.error.isNullOrEmpty()) {
                                newContent += "\n\n[Error: ${result.error}]"
                            }
                            // Detect outputs / artifacts when turn completes
                            val detected = bufferManager.extractReferencedFiles(newContent, newTools)
                            if (detected.isNotEmpty()) {
                                newAttachments = (newAttachments + detected).distinctBy { it.path }
                            }
                        }
                    }

                    msg.copy(content = newContent, thinking = newThinking, toolCalls = newTools, attachments = newAttachments)
                } else msg
            }

            // Persist conversation_id from result event into session
            val resultConvId = if (envelope.event == "result") envelope.result?.conversationId else null
            val updatedSessions = if (!resultConvId.isNullOrEmpty()) {
                state.sessions.map { s ->
                    if (s.id == state.currentSessionId) s.copy(conversationId = resultConvId) else s
                }
            } else state.sessions

            state.copy(
                messages = updatedMessages,
                sessions = updatedSessions,
                patchingBanner = if (envelope.event == "result") null else state.patchingBanner
            )
        }

        val convId = envelope.conversationId ?: envelope.result?.conversationId
        if (!convId.isNullOrEmpty()) {
            updateCurrentConversationId(convId)
        }
    }

    private fun updateCurrentConversationId(convId: String) {
        val curId = _uiState.value.currentSessionId ?: return
        val curSession = _uiState.value.sessions.find { it.id == curId } ?: return
        if (curSession.conversationId != convId) {
            val updated = curSession.copy(conversationId = convId)
            _uiState.update { state ->
                state.copy(sessions = state.sessions.map { if (it.id == curId) updated else it })
            }
            viewModelScope.launch {
                sessionRepository.updateSessionMetadata(updated)
            }
        }
    }

    fun toggleThinkingCollapse(messageId: String) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { msg ->
                    if (msg.id == messageId) msg.copy(isThinkingCollapsed = !msg.isThinkingCollapsed) else msg
                }
            )
        }
    }

    fun cancelActiveRun() {
        processManager.cancelActiveProcess()
        _uiState.update { it.copy(isStreaming = false) }
    }

    /**
     * Полноценный откат диалога (Undo / Rewind как в agy binary).
     * - Находит индекс выбранного сообщения.
     * - Если это сообщение пользователя: удаляет все сообщения после него (и само сообщение, если редактируется),
     *   возвращает текст промпта в поле ввода и восстанавливает вложения в буфер.
     * - Если это ответ ассистента: удаляет все сообщения после него.
     * - Синхронно сохраняет усеченную сессию на диске (sessionRepository.saveSession).
     * - Синхронизирует историю NativeAgentEngine.
     */
    fun rewindToMessage(messageId: String): String? {
        val currentMessages = _uiState.value.messages
        val index = currentMessages.indexOfFirst { it.id == messageId }
        if (index < 0) return null

        val targetMessage = currentMessages[index]

        if (_uiState.value.isStreaming) {
            cancelActiveRun()
        }

        val (truncatedMessages, restoredText) = if (targetMessage.role == MessageRole.USER) {
            val remaining = currentMessages.take(index)
            if (targetMessage.safeAttachments.isNotEmpty()) {
                _uiState.update { it.copy(pendingAttachments = targetMessage.safeAttachments) }
            }
            Pair(remaining, targetMessage.content)
        } else {
            val remaining = currentMessages.take(index + 1)
            Pair(remaining, null)
        }

        val curId = _uiState.value.currentSessionId
        val currentSession = _uiState.value.sessions.find { it.id == curId }
        val updatedSession = currentSession?.copy(updatedAt = System.currentTimeMillis())

        _uiState.update { state ->
            state.copy(
                messages = truncatedMessages,
                sessions = if (curId != null && updatedSession != null) {
                    state.sessions.map { s -> if (s.id == curId) updatedSession else s }
                } else state.sessions,
                isStreaming = false,
                errorBanner = null
            )
        }

        if (updatedSession != null) {
            viewModelScope.launch(Dispatchers.IO) {
                sessionRepository.saveSession(updatedSession, truncatedMessages)
            }
            processManager.rewindConversation(updatedSession.conversationId, truncatedMessages)
        }

        return restoredText
    }
}
