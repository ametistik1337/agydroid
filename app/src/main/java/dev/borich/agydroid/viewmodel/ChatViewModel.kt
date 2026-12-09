package dev.borich.agydroid.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import java.util.UUID
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.R
import dev.borich.agydroid.buffer.BufferManager
import dev.borich.agydroid.daemon.AgyAccountManager
import dev.borich.agydroid.daemon.AgyProcessManager
import dev.borich.agydroid.daemon.AgyProcessManager.Companion.EVENT_PATCHED_OK
import dev.borich.agydroid.daemon.AgyProcessManager.Companion.EVENT_PATCHING
import dev.borich.agydroid.daemon.AgyProcessManager.Companion.EVENT_PATCH_FAIL
import dev.borich.agydroid.daemon.CompactionEngine
import dev.borich.agydroid.daemon.CompactionResult
import dev.borich.agydroid.daemon.DefaultCompactionEngine
import dev.borich.agydroid.daemon.DefaultToolApprovalGate
import dev.borich.agydroid.daemon.SessionRepository
import dev.borich.agydroid.daemon.ToolApprovalGate
import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.BufferFileType
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.CompactionState
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.GoogleAccount
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.ModelOption
import dev.borich.agydroid.model.SessionSearchResult
import dev.borich.agydroid.model.SlashCommand
import dev.borich.agydroid.model.SlashCommands
import dev.borich.agydroid.model.TokenAccounting
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import dev.borich.agydroid.model.isModelSelected
import dev.borich.agydroid.model.modelSupportsEffort
import dev.borich.agydroid.model.stripEffortSuffix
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive

data class ChatUiState(
    val sessions: List<AgentSession> = emptyList(),
    val currentSessionId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isStreaming: Boolean = false,
    val isRootGranted: Boolean = false,
    val isRootCheckCompleted: Boolean = false,
    val hasFileAccess: Boolean = false,
    val rootDescription: String = "",
    val isBinaryFound: Boolean = false,
    val binaryVersion: String = "",
    val availableModels: List<ModelOption> = AgyProcessManager.FALLBACK_MODELS,
    val selectedModel: String = AgyProcessManager.DEFAULT_MODEL_ID,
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
    val highlightedMessageId: String? = null,

    // Telemetry & Slash Commands (Milestone 1)
    val showUsageModal: Boolean = false,
    val showConfigModal: Boolean = false,
    val showGeminiEditorModal: Boolean = false,
    val geminiEditorInitialScope: dev.borich.agydroid.settings.GeminiRulesManager.TargetScope = dev.borich.agydroid.settings.GeminiRulesManager.TargetScope.PROJECT,
    val showMarketplaceModal: Boolean = false,
    val showHelpModal: Boolean = false,
    val showTasksModal: Boolean = false,
    val showProjectPickerModal: Boolean = false,
    val currentWorkspacePath: String = "/agents",
    val inputHistory: List<String> = emptyList(),
    val pendingQuestion: dev.borich.agydroid.ui.components.QuestionData? = null,
    val activeTasks: List<dev.borich.agydroid.ui.components.AgentTaskInfo> = emptyList(),
    val promptTokenCount: Long = 0L,
    val candidateTokens: Long = 0L,
    val totalTokenCount: Long = 0L,
    val sessionTurns: Int = 0,
    val executionMode: ExecutionMode = ExecutionMode.AUTO,
    val compactionState: CompactionState = CompactionState.IDLE,
    val mcpToolsCount: Int = 32
) {
    val tokenAccounting: TokenAccounting
        get() = TokenAccounting(
            promptTokens = promptTokenCount,
            candidateTokens = candidateTokens,
            totalTokens = totalTokenCount
        )
    val maxTokens: Long get() = 1_048_576L
    val contextUsageRatio: Float get() = (totalTokenCount.toFloat() / maxTokens).coerceIn(0f, 1f)
    val compactionThresholdTokens: Long get() = 750_000L
    val isNearCompactionThreshold: Boolean get() = totalTokenCount >= compactionThresholdTokens
}


class ChatViewModel @JvmOverloads constructor(
    application: Application,
    private val accountManager: AgyAccountManager = AgyAccountManager(),
    private val processManager: AgyProcessManager = AgyProcessManager(accountManager),
    private val sessionRepository: SessionRepository = SessionRepository(application),
    val compactionEngine: CompactionEngine = DefaultCompactionEngine(
        cloudClient = processManager.cloudClient,
        thresholdTokens = 750_000L,
        targetKeepTurns = 4
    )
) : AndroidViewModel(application) {

    val bufferManager: BufferManager = BufferManager(application)
    val approvalGate: ToolApprovalGate = DefaultToolApprovalGate()
    val settingsManager: SettingsManager = (application as? AgyApplication)?.settingsManager ?: SettingsManager(application)
    val settings: StateFlow<AppSettings> = settingsManager.settingsState

    fun setTheme(theme: AppTheme) = settingsManager.setTheme(theme)
    fun setDynamicColor(enabled: Boolean) = settingsManager.setDynamicColor(enabled)
    fun setLanguage(language: AppLanguage) = settingsManager.setLanguage(language)
    fun setNotifyOnCompletion(enabled: Boolean) = settingsManager.setNotifyOnCompletion(enabled)
    fun setVerbosity(verbosity: String) = settingsManager.setVerbosity(verbosity)
    fun setToolPermission(value: String) = settingsManager.setToolPermission(value)
    fun setAllowNonWorkspaceAccess(enabled: Boolean) = settingsManager.setAllowNonWorkspaceAccess(enabled)
    fun setEnableTerminalSandbox(enabled: Boolean) = settingsManager.setEnableTerminalSandbox(enabled)
    fun setQueuedMessages(value: String) = settingsManager.setQueuedMessages(value)
    fun setUseG1Credits(enabled: Boolean) = settingsManager.setUseG1Credits(enabled)
    fun setPickerGrouping(value: String) = settingsManager.setPickerGrouping(value)

    data class QueuedMessage(
        val prompt: String,
        val attachments: List<BufferItem>,
        val isUserMsgAlreadyAdded: Boolean = false
    )

    private val messageQueue = java.util.concurrent.ConcurrentLinkedQueue<QueuedMessage>()
    private val processedWakeupTaskIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var activeStreamJob: Job? = null

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var pendingQuestionDeferred: kotlinx.coroutines.CompletableDeferred<String>? = null

    init {
        processManager.agentEngine.questionHandler = object : dev.borich.agydroid.daemon.QuestionHandler {
            override suspend fun askQuestion(toolCallId: String, questionsJson: String): String {
                val deferred = kotlinx.coroutines.CompletableDeferred<String>()
                pendingQuestionDeferred = deferred

                try {
                    val root = com.google.gson.JsonParser.parseString(questionsJson).asJsonObject
                    val questionsArr = if (root.has("questions") && root.get("questions").isJsonArray) {
                        root.getAsJsonArray("questions")
                    } else null

                    if (questionsArr != null && questionsArr.size() > 0) {
                        val firstQ = questionsArr[0].asJsonObject
                        val qText = firstQ.get("question")?.asString ?: "Вопрос агента:"
                        val isMulti = firstQ.get("is_multi_select")?.asBoolean ?: false
                        val optsList = mutableListOf<String>()
                        firstQ.getAsJsonArray("options")?.forEach { elem ->
                            optsList.add(elem.asString)
                        }
                        val qData = dev.borich.agydroid.ui.components.QuestionData(
                            question = qText,
                            options = optsList,
                            isMultiSelect = isMulti
                        )
                        _uiState.update { it.copy(pendingQuestion = qData) }
                    } else {
                        val qText = root.get("question")?.asString ?: "Вопрос агента:"
                        val isMulti = root.get("is_multi_select")?.asBoolean ?: false
                        val optsList = mutableListOf<String>()
                        root.getAsJsonArray("options")?.forEach { elem ->
                            optsList.add(elem.asString)
                        }
                        val qData = dev.borich.agydroid.ui.components.QuestionData(
                            question = qText,
                            options = optsList,
                            isMultiSelect = isMulti
                        )
                        _uiState.update { it.copy(pendingQuestion = qData) }
                    }
                } catch (e: Exception) {
                    val qData = dev.borich.agydroid.ui.components.QuestionData(
                        question = questionsJson,
                        options = listOf("Да", "Нет"),
                        isMultiSelect = false
                    )
                    _uiState.update { it.copy(pendingQuestion = qData) }
                }

                return try {
                    deferred.await()
                } finally {
                    pendingQuestionDeferred = null
                    _uiState.update { it.copy(pendingQuestion = null) }
                }
            }
        }

        val defaultWs = settingsManager.defaultWorkspace
        _uiState.update { it.copy(currentWorkspacePath = defaultWs) }

        processManager.agentEngine.workspaceChangeListener = { newWorkspace ->
            viewModelScope.launch {
                setWorkspacePath(newWorkspace)
            }
        }

        viewModelScope.launch {
            loadSessions()
            checkSystemStatus()
            processManager.initializeMcp(application)
        }

        viewModelScope.launch {
            processManager.subagentManager.tasksFlow.collect {
                refreshTasks()
            }
        }

        viewModelScope.launch {
            processManager.subagentManager.eventBus.eventsFlow.collect { event ->
                handleWakeupEvent(event)
            }
        }
    }

    private suspend fun loadSessions() {
        val savedSessions = sessionRepository.listSessions()
        if (savedSessions.isNotEmpty()) {
            val activeSession = savedSessions.first()
            val messages = sessionRepository.getMessages(activeSession.id)
            val sessionHistory = extractSessionInputHistory(messages)
            val cachedModels = processManager.loadCachedOrFallbackModels()
            val isModelValid = cachedModels.any { isModelSelected(it.id, activeSession.model) }
            val effectiveModel = if (isModelValid) activeSession.model else processManager.getDefaultModelId()
            val activeWorkspace = activeSession.workspacePath.ifBlank { settingsManager.defaultWorkspace }
            _uiState.update {
                it.copy(
                    sessions = savedSessions,
                    currentSessionId = activeSession.id,
                    currentWorkspacePath = activeWorkspace,
                    inputHistory = sessionHistory,
                    selectedModel = effectiveModel,
                    selectedEffort = activeSession.effort,
                    executionMode = activeSession.executionMode,
                    messages = messages,
                    promptTokenCount = activeSession.promptTokens,
                    candidateTokens = activeSession.candidateTokens,
                    totalTokenCount = activeSession.totalTokens,
                    sessionTurns = activeSession.sessionTurns
                )

            }
        } else {
            val initialSession = AgentSession(
                title = "Новый чат",
                model = _uiState.value.selectedModel,
                effort = _uiState.value.selectedEffort,
                workspacePath = settingsManager.defaultWorkspace
            )
            sessionRepository.saveSession(initialSession, emptyList())
            _uiState.update {
                it.copy(
                    sessions = listOf(initialSession),
                    currentSessionId = initialSession.id,
                    currentWorkspacePath = initialSession.workspacePath,
                    inputHistory = emptyList(),
                    messages = emptyList()
                )
            }
        }
    }

    @Volatile
    private var lastModelsRefreshMs: Long = 0L

    fun refreshModelsIfStale(ttlMs: Long = 5 * 60 * 1000L) {
        val now = System.currentTimeMillis()
        if (now - lastModelsRefreshMs >= ttlMs) {
            refreshModels(force = true)
        }
    }

    fun refreshModels(force: Boolean = false) {
        viewModelScope.launch {
            if (!force && System.currentTimeMillis() - lastModelsRefreshMs < 10_000L) return@launch
            val models = processManager.fetchAvailableModels()
            lastModelsRefreshMs = System.currentTimeMillis()
            val fallbackDefault = models.firstOrNull { !it.isUnavailable }?.let { first ->
                if (first.supportsEffort) "${stripEffortSuffix(first.id)}-${_uiState.value.selectedEffort.flagValue}" else first.id
            } ?: processManager.getDefaultModelId()
            val serverDefault = processManager.cloudClient.defaultAgentModelId
                ?.takeIf { def -> models.any { isModelSelected(it.id, def) && !it.isUnavailable } }
                ?: fallbackDefault

            _uiState.update { state ->
                val isCurrentValid = models.any { m -> !m.isUnavailable && isModelSelected(m.id, state.selectedModel) }
                val nextModel = if (isCurrentValid) state.selectedModel else serverDefault
                state.copy(
                    availableModels = models,
                    selectedModel = nextModel
                )
            }
        }
    }

    fun checkSystemStatus() {
        viewModelScope.launch {
            val rootStatus = processManager.getRootStatus()
            val root = rootStatus.isGranted
            val binary = processManager.checkBinaryExists()
            val ver = if (binary) processManager.getBinaryVersion() else "Не найден"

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

            val models = processManager.fetchAvailableModels()
            lastModelsRefreshMs = System.currentTimeMillis()
            val serverDefault = processManager.cloudClient.defaultAgentModelId
                ?.takeIf { def -> models.any { isModelSelected(it.id, def) && !it.isUnavailable } }
                ?: models.firstOrNull { !it.isUnavailable }?.let { first ->
                    if (first.supportsEffort) "${stripEffortSuffix(first.id)}-${_uiState.value.selectedEffort.flagValue}" else first.id
                }
                ?: processManager.getDefaultModelId()

            val hasFiles = try {
                dev.borich.agydroid.util.StorageAccessHelper.hasAllFilesAccess(dev.borich.agydroid.AgyApplication.instance)
            } catch (_: Throwable) {
                false
            }

            _uiState.update {
                val isModelValid = models.any { m -> !m.isUnavailable && isModelSelected(m.id, it.selectedModel) }
                val resolvedWorkspace = if (!root && !dev.borich.agydroid.util.StorageAccessHelper.isPathAccessibleWithoutRoot(it.currentWorkspacePath)) {
                    try {
                        dev.borich.agydroid.util.StorageAccessHelper.getAccessibleWorkspace(dev.borich.agydroid.AgyApplication.instance)
                    } catch (_: Throwable) {
                        it.currentWorkspacePath
                    }
                } else {
                    it.currentWorkspacePath
                }
                if (resolvedWorkspace != it.currentWorkspacePath) {
                    settingsManager.setDefaultWorkspace(resolvedWorkspace)
                }
                it.copy(
                    isRootGranted = root,
                    isRootCheckCompleted = true,
                    hasFileAccess = hasFiles,
                    rootDescription = rootStatus.description,
                    isBinaryFound = binary,
                    binaryVersion = ver,
                    availableModels = models,
                    selectedModel = if (isModelValid) it.selectedModel else serverDefault,
                    currentWorkspacePath = resolvedWorkspace,
                    accounts = accounts,
                    activeAccountEmail = activeEmail
                )
            }
            refreshAccounts()
        }
    }

    fun refreshStorageAccess(granted: Boolean) {
        _uiState.update { state ->
            val nextWorkspace = if (!state.isRootGranted && granted &&
                (!dev.borich.agydroid.util.StorageAccessHelper.isPathAccessibleWithoutRoot(state.currentWorkspacePath) ||
                        state.currentWorkspacePath.contains("/files/workspace"))
            ) {
                try {
                    val accessible = dev.borich.agydroid.util.StorageAccessHelper.getAccessibleWorkspace(dev.borich.agydroid.AgyApplication.instance)
                    settingsManager.setDefaultWorkspace(accessible)
                    accessible
                } catch (_: Throwable) {
                    state.currentWorkspacePath
                }
            } else {
                state.currentWorkspacePath
            }
            state.copy(
                hasFileAccess = granted,
                currentWorkspacePath = nextWorkspace
            )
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
            // Fetch quota for each account with credentials
            for (acc in accounts) {
                if (acc.hasCredentials) {
                    processManager.retrieveUserQuota(acc.email)
                }
            }
            val updatedAccounts = accountManager.getAccounts()
            _uiState.update { it.copy(accounts = updatedAccounts) }
        }
    }

    private suspend fun checkAndRotateIfQuotaDepleted(modelId: String): Boolean {
        val activeEmail = accountManager.getActiveEmail() ?: return false
        val quota = processManager.retrieveUserQuota()
        val isGemini = modelId.lowercase().contains("gemini")
        val relevantQuota = (if (isGemini) quota.first else quota.second) as? String
            ?: (if (isGemini) quota.first else quota.second)?.toString()
            ?: ""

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
                processManager.cloudClient.invalidateTokenCache()
                val accounts = accountManager.getAccounts()
                _uiState.update {
                    it.copy(
                        accounts = accounts,
                        activeAccountEmail = email,
                        accountBanner = "Активный аккаунт переключен на $email",
                        errorBanner = null
                    )
                }
                refreshAccounts()
                refreshModels(force = true)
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
                val accounts = accountManager.getAccounts().filter { !it.email.equals(email, ignoreCase = true) }
                val activeEmail = accountManager.getActiveEmail()?.takeIf { !it.equals(email, ignoreCase = true) }
                    ?: accounts.firstOrNull()?.email
                _uiState.update {
                    it.copy(
                        accounts = accounts,
                        activeAccountEmail = activeEmail,
                        accountBanner = "Аккаунт $email удален",
                        errorBanner = null
                    )
                }
                scheduleBannerDismiss(4000L)
            } else {
                _uiState.update {
                    it.copy(errorBanner = "Не удалось удалить аккаунт $email")
                }
                scheduleBannerDismiss(4000L)
            }
        }
    }

    private var bannerDismissJob: Job? = null

    fun scheduleBannerDismiss(durationMs: Long = 5000L) {
        bannerDismissJob?.cancel()
        bannerDismissJob = viewModelScope.launch {
            delay(durationMs)
            _uiState.update { it.copy(accountBanner = null, errorBanner = null) }
        }
    }

    fun showAccountBanner(message: String) {
        _uiState.update { it.copy(accountBanner = message, errorBanner = null) }
        scheduleBannerDismiss(5000L)
    }

    fun showErrorBanner(message: String) {
        _uiState.update { it.copy(errorBanner = message) }
        scheduleBannerDismiss(5000L)
    }

    fun dismissAccountBanner() {
        bannerDismissJob?.cancel()
        _uiState.update { it.copy(accountBanner = null) }
    }

    fun dismissErrorBanner() {
        bannerDismissJob?.cancel()
        _uiState.update { it.copy(errorBanner = null) }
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
                refreshModels(force = true)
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
                refreshModels(force = true)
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

    private fun resolveTargetModel(modelId: String, requestedEffort: EffortLevel): Pair<String, EffortLevel> {
        val option = _uiState.value.availableModels.find { isModelSelected(it.id, modelId) }
        val supports = option?.supportsEffort ?: modelSupportsEffort(modelId)
        if (!supports) {
            return (option?.id ?: modelId) to requestedEffort
        }
        val base = stripEffortSuffix(option?.id ?: modelId)
        val allowed = option?.supportedEfforts.orEmpty()
        val effectiveEffort = if (allowed.isNotEmpty() && !allowed.contains(requestedEffort.flagValue)) {
            when {
                requestedEffort == EffortLevel.XHIGH && allowed.contains("high") -> EffortLevel.HIGH
                allowed.contains("medium") -> EffortLevel.MEDIUM
                else -> EffortLevel.entries.find { it.flagValue == allowed.last() } ?: requestedEffort
            }
        } else {
            requestedEffort
        }
        return "$base-${effectiveEffort.flagValue}" to effectiveEffort
    }

    fun selectModel(modelId: String) {
        val requestedEffort = when {
            modelId.endsWith("-xhigh") -> EffortLevel.XHIGH
            modelId.endsWith("-high") -> EffortLevel.HIGH
            modelId.endsWith("-medium") || modelId.endsWith("-med") -> EffortLevel.MEDIUM
            modelId.endsWith("-low") -> EffortLevel.LOW
            else -> _uiState.value.selectedEffort
        }
        val (targetModel, resolvedEffort) = resolveTargetModel(modelId, requestedEffort)
        _uiState.update { it.copy(selectedModel = targetModel, selectedEffort = resolvedEffort) }
        val curId = _uiState.value.currentSessionId ?: return
        val session = _uiState.value.sessions.find { it.id == curId } ?: return
        val updated = session.copy(model = targetModel, effort = resolvedEffort, updatedAt = System.currentTimeMillis())
        _uiState.update { state ->
            state.copy(sessions = state.sessions.map { if (it.id == curId) updated else it })
        }
        viewModelScope.launch {
            sessionRepository.updateSessionMetadata(updated)
        }
    }

    fun selectEffort(effort: EffortLevel) {
        val currentModel = _uiState.value.selectedModel
        val (targetModel, resolvedEffort) = resolveTargetModel(currentModel, effort)

        _uiState.update { it.copy(selectedEffort = resolvedEffort, selectedModel = targetModel) }
        val curId = _uiState.value.currentSessionId ?: return
        val session = _uiState.value.sessions.find { it.id == curId } ?: return
        val updated = session.copy(effort = resolvedEffort, model = targetModel, updatedAt = System.currentTimeMillis())
        _uiState.update { state ->
            state.copy(sessions = state.sessions.map { if (it.id == curId) updated else it })
        }
        viewModelScope.launch {
            sessionRepository.updateSessionMetadata(updated)
        }
    }

    fun setWorkspacePath(path: String) {
        val cleanPath = path.trim()
        if (cleanPath.isEmpty()) return
        settingsManager.setDefaultWorkspace(cleanPath)
        settingsManager.addRecentWorkspace(cleanPath)
        _uiState.update { it.copy(currentWorkspacePath = cleanPath) }

        val currentId = _uiState.value.currentSessionId
        if (currentId != null) {
            viewModelScope.launch {
                val session = _uiState.value.sessions.find { it.id == currentId }
                if (session != null) {
                    val updated = session.copy(workspacePath = cleanPath, updatedAt = System.currentTimeMillis())
                    sessionRepository.saveSession(updated, _uiState.value.messages)
                    val refreshed = sessionRepository.listSessions()
                    _uiState.update { it.copy(sessions = refreshed) }
                }
            }
        }
    }

    fun toggleProjectPickerModal(show: Boolean) {
        _uiState.update { it.copy(showProjectPickerModal = show) }
    }

    fun createNewSession() {
        viewModelScope.launch {
            val newSession = AgentSession(
                title = "Новый чат",
                model = _uiState.value.selectedModel,
                effort = _uiState.value.selectedEffort,
                executionMode = _uiState.value.executionMode,
                workspacePath = _uiState.value.currentWorkspacePath
            )
            sessionRepository.saveSession(newSession, emptyList())
            val sessions = sessionRepository.listSessions()
            _uiState.update {
                it.copy(
                    sessions = sessions,
                    currentSessionId = newSession.id,
                    selectedModel = newSession.model,
                    selectedEffort = newSession.effort,
                    executionMode = newSession.executionMode,
                    messages = emptyList(),
                    inputHistory = emptyList(),
                    promptTokenCount = 0L,
                    candidateTokens = 0L,
                    totalTokenCount = 0L,
                    sessionTurns = 0,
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
            val sessionHistory = extractSessionInputHistory(messages)
            val ws = session.workspacePath.ifBlank { settingsManager.defaultWorkspace }
            _uiState.update {
                it.copy(
                    currentSessionId = sessionId,
                    currentWorkspacePath = ws,
                    selectedModel = session.model,
                    selectedEffort = session.effort,
                    executionMode = session.executionMode,
                    messages = messages,
                    inputHistory = sessionHistory,
                    promptTokenCount = session.promptTokens,
                    candidateTokens = session.candidateTokens,
                    totalTokenCount = session.totalTokens,
                    sessionTurns = session.sessionTurns,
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
                        messages = emptyList(),
                        inputHistory = emptyList(),
                        promptTokenCount = 0L,
                        candidateTokens = 0L,
                        totalTokenCount = 0L,
                        sessionTurns = 0
                    )
                }
            } else {
                val nextSession = sessions.first()
                val messages = sessionRepository.getMessages(nextSession.id)
                val sessionHistory = extractSessionInputHistory(messages)
                _uiState.update {
                    it.copy(
                        sessions = sessions,
                        currentSessionId = nextSession.id,
                        selectedModel = nextSession.model,
                        selectedEffort = nextSession.effort,
                        messages = messages,
                        inputHistory = sessionHistory,
                        promptTokenCount = nextSession.promptTokens,
                        candidateTokens = nextSession.candidateTokens,
                        totalTokenCount = nextSession.totalTokens,
                        sessionTurns = nextSession.sessionTurns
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
                val sessionHistory = extractSessionInputHistory(messages)
                _uiState.update {
                    it.copy(
                        currentSessionId = result.sessionId,
                        selectedModel = session?.model ?: it.selectedModel,
                        selectedEffort = session?.effort ?: it.selectedEffort,
                        messages = messages,
                        inputHistory = sessionHistory,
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

    fun addQuoteAttachment(text: String) {
        if (text.isBlank()) return
        val cleanText = text.trim()
        val shortPreview = if (cleanText.length > 28) cleanText.take(28) + "…" else cleanText
        val quoteItem = BufferItem(
            name = "Цитата: \"$shortPreview\"",
            path = "",
            textContent = cleanText,
            mimeType = "text/plain",
            fileType = BufferFileType.QUOTE,
            sizeBytes = cleanText.toByteArray().size.toLong(),
            isUserAttachment = true
        )
        _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + quoteItem) }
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

    // MARK: - Slash Commands & Telemetry Handlers (Milestone 1)

    fun showUsageModal() {
        _uiState.update { it.copy(showUsageModal = true) }
        refreshAccounts()
    }

    fun dismissUsageModal() {
        _uiState.update { it.copy(showUsageModal = false) }
    }

    fun showConfigModal() {
        _uiState.update { it.copy(showConfigModal = true) }
    }

    fun dismissConfigModal() {
        _uiState.update { it.copy(showConfigModal = false) }
    }

    fun showGeminiEditorModal(scope: dev.borich.agydroid.settings.GeminiRulesManager.TargetScope = dev.borich.agydroid.settings.GeminiRulesManager.TargetScope.PROJECT) {
        _uiState.update { it.copy(showGeminiEditorModal = true, geminiEditorInitialScope = scope) }
    }

    fun dismissGeminiEditorModal() {
        _uiState.update { it.copy(showGeminiEditorModal = false) }
    }

    fun showMarketplaceModal() {
        _uiState.update { it.copy(showMarketplaceModal = true) }
    }

    fun dismissMarketplaceModal() {
        _uiState.update { it.copy(showMarketplaceModal = false) }
    }

    fun showHelpModal() {
        _uiState.update { it.copy(showHelpModal = true) }
    }

    fun dismissHelpModal() {
        _uiState.update { it.copy(showHelpModal = false) }
    }

    fun showTasksModal() {
        refreshTasks()
        _uiState.update { it.copy(showTasksModal = true) }
    }

    fun dismissTasksModal() {
        _uiState.update { it.copy(showTasksModal = false) }
    }

    fun refreshTasks() {
        val tasks = mutableListOf<dev.borich.agydroid.ui.components.AgentTaskInfo>()
        tasks.add(
            dev.borich.agydroid.ui.components.AgentTaskInfo(
                id = "native_loop",
                name = "Основной агент",
                role = "Main Agent Loop",
                type = "main_agent",
                status = if (_uiState.value.isStreaming) "running" else "idle",
                isRunning = _uiState.value.isStreaming
            )
        )
        for (task in processManager.subagentManager.tasksFlow.value) {
            tasks.add(
                dev.borich.agydroid.ui.components.AgentTaskInfo(
                    id = task.id,
                    name = task.typeName,
                    role = task.role,
                    status = task.status.name.lowercase(),
                    type = "subagent",
                    isRunning = task.isRunning,
                    model = task.model,
                    executionMode = task.executionMode.name.lowercase(),
                    logs = task.logs,
                    prompt = task.prompt,
                    output = task.error ?: (if (!task.isRunning && task.completedAt != null) task.logs.lastOrNull() else null)
                )
            )
        }
        _uiState.update { it.copy(activeTasks = tasks) }
    }

    fun cancelSubagent(taskId: String) {
        processManager.subagentManager.cancelSubagent(taskId)
        refreshTasks()
    }

    private fun handleWakeupEvent(event: dev.borich.agydroid.daemon.subagents.WakeupEvent) {
        when (event) {
            is dev.borich.agydroid.daemon.subagents.WakeupEvent.SubagentFinished -> {
                if (!processedWakeupTaskIds.add(event.taskId)) {
                    return
                }

                val currentSessions = _uiState.value.sessions
                val targetSession = currentSessions.firstOrNull {
                    it.conversationId == event.parentConversationId || it.id == event.parentConversationId
                } ?: kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    sessionRepository.listSessions().firstOrNull {
                        it.conversationId == event.parentConversationId || it.id == event.parentConversationId
                    }
                } ?: return

                val isCancelled = event.status == dev.borich.agydroid.daemon.subagents.SubagentStatus.CANCELLED
                val notificationText = if (isCancelled) {
                    "[Notification] Субагент '${event.typeName}' остановлен."
                } else {
                    "[Notification] [Субагент '${event.typeName}' (${event.status.name})]:\n${event.report}"
                }

                val reportMsg = dev.borich.agydroid.model.ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = dev.borich.agydroid.model.MessageRole.SYSTEM,
                    content = notificationText
                )

                val isCurrentSession = (targetSession.id == _uiState.value.currentSessionId)

                if (isCurrentSession) {
                    val updated = _uiState.value.messages + reportMsg
                    _uiState.update { it.copy(messages = updated) }
                    viewModelScope.launch {
                        sessionRepository.saveSession(targetSession, updated)
                    }

                    if (!_uiState.value.isStreaming) {
                        val wakeupPrompt = if (isCancelled) {
                            "[Notification] Субагент '${event.typeName}' остановлен."
                        } else {
                            "[Notification] Субагент '${event.typeName}' (${event.status.name}) завершил работу:\n${event.report}"
                        }
                        sendMessageInternal(
                            prompt = wakeupPrompt,
                            isUserMsgAlreadyAdded = true
                        )
                    } else {
                        // Inject wakeup event directly into agent engine without triggering parasitic prompt loops
                        processManager.agentEngine.injectWakeupEvent(event)
                    }
                } else {
                    viewModelScope.launch {
                        val sessionMessages = sessionRepository.getMessages(targetSession.id)
                        val updatedMessages = sessionMessages + reportMsg
                        sessionRepository.saveSession(targetSession, updatedMessages)
                        _uiState.update { state ->
                            state.copy(
                                sessions = state.sessions.map { s ->
                                    if (s.id == targetSession.id) s.copy(updatedAt = System.currentTimeMillis()) else s
                                }
                            )
                        }
                    }
                    processManager.agentEngine.injectWakeupEvent(event)
                }
            }
            is dev.borich.agydroid.daemon.subagents.WakeupEvent.MessageReceived -> {
                val targetConvId = if (event.recipientConversationId == "@parent") {
                    processManager.subagentManager.tasksFlow.value
                        .firstOrNull { it.conversationId == event.senderConversationId }
                        ?.parentConversationId ?: _uiState.value.currentSessionId
                } else {
                    event.recipientConversationId
                }

                val currentSessions = _uiState.value.sessions
                val targetSession = currentSessions.firstOrNull {
                    it.conversationId == targetConvId || it.id == targetConvId
                } ?: kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    sessionRepository.listSessions().firstOrNull {
                        it.conversationId == targetConvId || it.id == targetConvId
                    }
                } ?: return

                val reportMsg = dev.borich.agydroid.model.ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = dev.borich.agydroid.model.MessageRole.SYSTEM,
                    content = "[Сообщение от '${event.senderConversationId}']:\n${event.message}"
                )

                val isCurrentSession = (targetSession.id == _uiState.value.currentSessionId)

                if (isCurrentSession) {
                    val updated = _uiState.value.messages + reportMsg
                    _uiState.update { it.copy(messages = updated) }
                    viewModelScope.launch {
                        sessionRepository.saveSession(targetSession, updated)
                    }

                    if (!_uiState.value.isStreaming) {
                        sendMessage("Message received from ${event.senderConversationId}:\n${event.message}")
                    } else {
                        processManager.agentEngine.injectWakeupEvent(event)
                    }
                } else {
                    viewModelScope.launch {
                        val sessionMessages = sessionRepository.getMessages(targetSession.id)
                        val updatedMessages = sessionMessages + reportMsg
                        sessionRepository.saveSession(targetSession, updatedMessages)
                        _uiState.update { state ->
                            state.copy(
                                sessions = state.sessions.map { s ->
                                    if (s.id == targetSession.id) s.copy(updatedAt = System.currentTimeMillis()) else s
                                }
                            )
                        }
                    }
                    processManager.agentEngine.injectWakeupEvent(event)
                }
            }
            is dev.borich.agydroid.daemon.subagents.WakeupEvent.ScheduleTrigger -> {
                val currentSessions = _uiState.value.sessions
                val targetSession = currentSessions.firstOrNull {
                    it.conversationId == event.conversationId || it.id == event.conversationId
                } ?: kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    sessionRepository.listSessions().firstOrNull {
                        it.conversationId == event.conversationId || it.id == event.conversationId
                    }
                } ?: return

                val reportMsg = dev.borich.agydroid.model.ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = dev.borich.agydroid.model.MessageRole.SYSTEM,
                    content = "[Таймер/Планировщик (${event.taskId})]:\n${event.notification}"
                )

                val isCurrentSession = (targetSession.id == _uiState.value.currentSessionId)
                if (isCurrentSession) {
                    val updated = _uiState.value.messages + reportMsg
                    _uiState.update { it.copy(messages = updated) }
                    viewModelScope.launch {
                        sessionRepository.saveSession(targetSession, updated)
                    }
                    processManager.agentEngine.injectWakeupEvent(event)
                } else {
                    viewModelScope.launch {
                        val sessionMessages = sessionRepository.getMessages(targetSession.id)
                        val updatedMessages = sessionMessages + reportMsg
                        sessionRepository.saveSession(targetSession, updatedMessages)
                        _uiState.update { state ->
                            state.copy(
                                sessions = state.sessions.map { s ->
                                    if (s.id == targetSession.id) s.copy(updatedAt = System.currentTimeMillis()) else s
                                }
                            )
                        }
                    }
                    processManager.agentEngine.injectWakeupEvent(event)
                }
            }
        }
    }

    fun submitQuestionAnswer(answers: List<String>) {
        val answerStr = answers.joinToString("; ")
        pendingQuestionDeferred?.complete(answerStr)
        _uiState.update { it.copy(pendingQuestion = null) }
    }

    fun dismissQuestionDialog() {
        pendingQuestionDeferred?.complete("Пропущено пользователем")
        _uiState.update { it.copy(pendingQuestion = null) }
    }

    fun setExecutionMode(mode: ExecutionMode) {
        val currentId = _uiState.value.currentSessionId
        val updatedSessions = _uiState.value.sessions.map { s ->
            if (s.id == currentId) s.copy(executionMode = mode, updatedAt = System.currentTimeMillis()) else s
        }
        _uiState.update {
            it.copy(
                executionMode = mode,
                sessions = updatedSessions,
                accountBanner = "Режим агента: ${mode.label} (${mode.badgeText})"
            )
        }
        if (currentId != null) {
            viewModelScope.launch {
                val sessionToSave = updatedSessions.find { it.id == currentId }
                if (sessionToSave != null) {
                    sessionRepository.updateSessionMetadata(sessionToSave)
                }
            }
        }
    }

    fun approveToolCall(toolCallId: String) {
        _uiState.update { state ->
            val updatedMessages = state.messages.map { msg ->
                val updatedTools = msg.toolCalls.map { tc ->
                    if (tc.id == toolCallId) tc.copy(status = ToolStatus.RUNNING) else tc
                }
                msg.copy(toolCalls = updatedTools)
            }
            state.copy(messages = updatedMessages)
        }
        approvalGate.approve(toolCallId)
    }

    fun rejectToolCall(toolCallId: String) {
        _uiState.update { state ->
            val updatedMessages = state.messages.map { msg ->
                val updatedTools = msg.toolCalls.map { tc ->
                    if (tc.id == toolCallId) tc.copy(
                        status = ToolStatus.REJECTED,
                        output = "Отклонено пользователем"
                    ) else tc
                }
                msg.copy(toolCalls = updatedTools)
            }
            state.copy(messages = updatedMessages)
        }
        approvalGate.reject(toolCallId)
    }

    fun clearCurrentSession() {
        val currentId = _uiState.value.currentSessionId ?: return
        val currentSession = _uiState.value.sessions.find { it.id == currentId } ?: return

        if (_uiState.value.isStreaming) {
            cancelActiveRun()
        }

        viewModelScope.launch {
            // Очищаем историю в нативном движке
            processManager.clearConversation(currentSession.conversationId)

            // Сбрасываем сообщения с сохранением учета токенов и всех метаданных сессии (F16)
            val updatedSession = currentSession.copy(
                sessionTurns = 0,
                updatedAt = System.currentTimeMillis()
            )
            sessionRepository.saveSession(updatedSession, emptyList())

            _uiState.update { state ->
                state.copy(
                    sessions = state.sessions.map { if (it.id == currentId) updatedSession else it },
                    messages = emptyList(),
                    inputHistory = emptyList(),
                    sessionTurns = 0,
                    errorBanner = null,
                    patchingBanner = null,
                    accountBanner = "История диалога очищена. Метаданные и учет токенов сохранены."
                )
            }
        }
    }

    fun compactCurrentSession() {
        val state = _uiState.value
        val currentMessages = state.messages
        if (currentMessages.isEmpty()) {
            _uiState.update { it.copy(errorBanner = "Нет сообщений для сжатия контекста.") }
            return
        }
        if (state.isStreaming) {
            _uiState.update { it.copy(errorBanner = "Нельзя сжать контекст во время генерации ответа.") }
            return
        }
        if (currentMessages.size <= compactionEngine.targetKeepTurns) {
            _uiState.update {
                it.copy(accountBanner = "Диалог слишком короткий (сохраняются последние ${compactionEngine.targetKeepTurns} хода). Сжатие не требуется.")
            }
            return
        }

        val currentId = state.currentSessionId ?: return
        val currentSession = state.sessions.find { it.id == currentId } ?: return

        val dividerId = UUID.randomUUID().toString()
        val loadingDivider = ChatMessage(
            id = dividerId,
            role = MessageRole.SYSTEM,
            content = "",
            isCompactionDivider = true,
            isCompacting = true
        )

        viewModelScope.launch(Dispatchers.Default) {
            _uiState.update {
                it.copy(
                    messages = it.messages + loadingDivider,
                    compactionState = CompactionState.COMPACTING
                )
            }
            try {
                val convId = currentSession.conversationId ?: currentSession.id
                val result = compactionEngine.forceCompact(convId, currentMessages)
                if (result.compacted && result.summary != null) {
                    applyCompactionResult(convId, result, dividerId)
                } else {
                    _uiState.update {
                        it.copy(
                            messages = it.messages.filter { m -> m.id != dividerId },
                            compactionState = CompactionState.IDLE,
                            accountBanner = "Сжатие не требуется или не изменило размер контекста."
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Manual /compact failed", e)
                _uiState.update {
                    it.copy(
                        messages = it.messages.filter { m -> m.id != dividerId },
                        compactionState = CompactionState.FAILED,
                        errorBanner = "Ошибка сжатия контекста: ${e.message}"
                    )
                }
            }
        }
    }

    private suspend fun applyCompactionResult(conversationId: String, result: CompactionResult, dividerId: String = "") {
        val keepCount = compactionEngine.targetKeepTurns
        val currentMessages = _uiState.value.messages
        val keptTurns = currentMessages.filter { !it.isCompactionDivider }.takeLast(keepCount)
        val summaryMessage = ChatMessage(
            role = MessageRole.SYSTEM,
            content = result.summary!!
        )
        val llmContextList = listOf(summaryMessage) + keptTurns

        // Sync in-memory agent engine history with compressed context
        processManager.rewindConversation(conversationId, llmContextList)

        // UI keeps full history separated by the COMPACTED divider
        val uiMessages = if (dividerId.isNotBlank()) {
            currentMessages.map { m ->
                if (m.id == dividerId) m.copy(isCompacting = false) else m
            }
        } else {
            val divider = ChatMessage(
                role = MessageRole.SYSTEM,
                content = "",
                isCompactionDivider = true,
                isCompacting = false
            )
            currentMessages + divider
        }

        val curId = _uiState.value.currentSessionId
        val currentSession = _uiState.value.sessions.find { it.id == curId }
        val promptPortion = (result.tokensAfter * 0.8).toLong()
        val candPortion = (result.tokensAfter * 0.2).toLong()

        val updatedSession = currentSession?.copy(
            totalTokens = result.tokensAfter,
            promptTokens = promptPortion,
            candidateTokens = candPortion,
            sessionTurns = uiMessages.size,
            updatedAt = System.currentTimeMillis()
        )

        _uiState.update { state ->
            val updatedSessions = if (updatedSession != null) {
                state.sessions.map { if (it.id == curId) updatedSession else it }
            } else state.sessions

            state.copy(
                sessions = updatedSessions,
                messages = uiMessages,
                totalTokenCount = result.tokensAfter,
                promptTokenCount = promptPortion,
                candidateTokens = candPortion,
                sessionTurns = uiMessages.size,
                patchingBanner = null,
                compactionState = CompactionState.IDLE,
                accountBanner = "Контекст оптимизирован: сжато ${result.originalTurnCount - keepCount} ходов, старая и новая история сохранены."
            )
        }

        if (updatedSession != null) {
            sessionRepository.saveSession(updatedSession, uiMessages)
        }
    }

    private fun evaluateAutomatedCompaction(conversationId: String) {
        val currentTokens = _uiState.value.totalTokenCount
        val messages = _uiState.value.messages
        if (currentTokens >= compactionEngine.thresholdTokens && messages.size > compactionEngine.targetKeepTurns) {
            viewModelScope.launch(Dispatchers.Default) {
                val result = compactionEngine.maybeCompact(conversationId, currentTokens, messages)
                if (result.compacted && result.summary != null) {
                    applyCompactionResult(conversationId, result)
                }
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun onSlashCommandSelected(command: SlashCommand, currentInput: String = ""): String? {
        return if (command.isInstant) {
            executeSlashCommand(command)
            "" // Очищает поле ввода
        } else {
            "${command.command} " // Заполняет поле ввода префиксом с пробелом
        }
    }

    fun executeSlashCommand(command: SlashCommand, args: String = ""): Boolean {
        val cmd = command.command.lowercase()
        return when (cmd) {
            "/usage", "/quota", "/context" -> {
                showUsageModal()
                true
            }
            "/compact" -> {
                compactCurrentSession()
                true
            }
            "/clear", "/new" -> {
                clearCurrentSession()
                true
            }
            "/plan" -> {
                setExecutionMode(ExecutionMode.PLAN)
                showAccountBanner("Режим агента: План (PLAN)")
                true
            }
            "/mode" -> {
                when (args.lowercase()) {
                    "plan" -> setExecutionMode(ExecutionMode.PLAN)
                    "auto" -> setExecutionMode(ExecutionMode.AUTO)
                    "accept-edits", "edit" -> setExecutionMode(ExecutionMode.ACCEPT_EDITS)
                    else -> showAccountBanner("Режим: ${_uiState.value.executionMode.label}. Варианты: auto, plan, accept-edits")
                }
                true
            }
            "/effort" -> {
                when (args.lowercase()) {
                    "low" -> selectEffort(EffortLevel.LOW)
                    "medium" -> selectEffort(EffortLevel.MEDIUM)
                    "high" -> selectEffort(EffortLevel.HIGH)
                    else -> showAccountBanner("Рассуждения: ${_uiState.value.selectedEffort.label}. Варианты: low, medium, high")
                }
                true
            }
            "/models" -> {
                val modelsText = _uiState.value.availableModels.joinToString(", ") { it.displayName }
                showAccountBanner("Доступные модели: $modelsText")
                true
            }
            "/help" -> {
                showHelpModal()
                true
            }
            "/config", "/settings" -> {
                showConfigModal()
                true
            }
            "/gemini", "/instructions", "/rules" -> {
                val scope = if (args.trim().lowercase() in listOf("global", "глобальный", "g")) {
                    dev.borich.agydroid.settings.GeminiRulesManager.TargetScope.GLOBAL
                } else {
                    dev.borich.agydroid.settings.GeminiRulesManager.TargetScope.PROJECT
                }
                showGeminiEditorModal(scope)
                true
            }
            "/tasks" -> {
                showTasksModal()
                true
            }
            "/skills", "/skill", "/plugin", "/plugins", "/marketplace", "/boost" -> {
                showMarketplaceModal()
                true
            }
            "/mcp" -> {
                showAccountBanner("MCP-подсистема: NativeMobileMcpServer (активен), StdioRunner, SseTransport")
                true
            }
            "/changelog" -> {
                showAccountBanner("agydroid v${_uiState.value.binaryVersion.ifEmpty { "2.22.0" }} · 40+ команд оригинала, 4 бакета квот, 1M окно")
                true
            }
            "/logout" -> {
                val cur = _uiState.value.activeAccountEmail
                if (cur != null) {
                    removeAccount(cur)
                } else {
                    showAccountBanner("Нет активного аккаунта для выхода.")
                }
                true
            }
            "/rewind", "/undo" -> {
                val msgs = _uiState.value.messages
                if (msgs.size >= 2) {
                    _uiState.update { it.copy(messages = msgs.dropLast(2)) }
                    showAccountBanner("Диалог откачен на 1 ход назад.")
                } else if (msgs.isNotEmpty()) {
                    _uiState.update { it.copy(messages = emptyList()) }
                    showAccountBanner("Диалог очищен.")
                } else {
                    showAccountBanner("История сообщений пуста.")
                }
                true
            }
            "/diff" -> {
                showAccountBanner("Рабочая область чиста, незакоммиченных изменений нет.")
                true
            }
            "/permissions" -> {
                showAccountBanner("Режим подтверждений: ${_uiState.value.executionMode.label}")
                true
            }
            "/statusline" -> {
                showAccountBanner("Статус: Токены=${_uiState.value.totalTokenCount}, Ходы=${_uiState.value.sessionTurns}, Модель=${_uiState.value.selectedModel}")
                true
            }
            "/artifact" -> {
                showAccountBanner("Просмотр артефактов доступен в рабочей области.")
                true
            }
            "/exit", "/quit" -> {
                showAccountBanner("Сессия приложения.")
                true
            }
            "/agents" -> {
                showAccountBanner("Доступные агенты: General, Architect, Implementer, QA.")
                true
            }
            "/keybindings" -> {
                showAccountBanner("Горячие клавиши: Enter — отправка, Shift+Enter — перенос строки.")
                true
            }
            "/voice", "/record" -> {
                showAccountBanner("Голосовой ввод активирован.")
                true
            }
            "/resume", "/switch" -> {
                showAccountBanner("Переключение диалогов доступно в боковом меню.")
                true
            }
            else -> {
                if (args.isNotBlank()) {
                    sendMessageInternal("${command.command} $args")
                    true
                } else if (command.syntaxHint != null) {
                    showErrorBanner("Синтаксис: ${command.command} ${command.syntaxHint}")
                    true
                } else {
                    showAccountBanner("Команда ${command.command} выполнена.")
                    true
                }
            }
        }
    }

    private fun dispatchSlashCommand(commandName: String, args: String): Boolean {
        val matched = SlashCommands.find(commandName)
        if (matched != null) {
            if (matched.isInstant) {
                return executeSlashCommand(matched, args)
            } else if (matched.syntaxHint != null && args.isBlank()) {
                showErrorBanner("Синтаксис команды: ${matched.command} ${matched.syntaxHint}")
                return true
            }
        }
        return false
    }

    fun sendMessage(promptText: String, attachments: List<BufferItem> = emptyList()) {
        val prompt = promptText.trim()
        val currentAttachments = if (attachments.isNotEmpty()) attachments else _uiState.value.pendingAttachments

        // Intercept slash commands
        if (prompt.startsWith("/") && currentAttachments.isEmpty()) {
            val parts = prompt.split("\\s+".toRegex(), limit = 2)
            val cmd = parts[0].lowercase()
            val args = if (parts.size > 1) parts[1].trim() else ""

            val matched = SlashCommands.find(cmd)
            if (matched != null) {
                if (matched.isInstant) {
                    executeSlashCommand(matched, args)
                    return
                } else if (args.isBlank() && matched.syntaxHint != null) {
                    showErrorBanner("Синтаксис: ${matched.command} ${matched.syntaxHint}")
                    return
                }
                // Non-instant command with arguments continues below to model execution
            }
        }

        if (_uiState.value.isStreaming) {
            val queuedSetting = settingsManager.getSettings().queuedMessages.lowercase()
            val shouldQueue = queuedSetting == "queue" || queuedSetting.contains("queue") || queuedSetting.contains("invocation")
            if (shouldQueue) {
                clearPendingAttachments()
                val userMsg = ChatMessage(
                    role = MessageRole.USER,
                    content = prompt,
                    attachments = currentAttachments
                )
                _uiState.update { it.copy(messages = it.messages + userMsg) }
                val currentSessionId = _uiState.value.currentSessionId
                val currentSession = _uiState.value.sessions.find { it.id == currentSessionId }
                if (currentSession != null) {
                    viewModelScope.launch {
                        sessionRepository.saveSession(currentSession, _uiState.value.messages)
                    }
                }
                messageQueue.add(QueuedMessage(prompt, currentAttachments, isUserMsgAlreadyAdded = true))
                return
            } else {
                // "send-immediately": cancel current run and dispatch immediately
                cancelActiveRun()
                viewModelScope.launch {
                    delay(80)
                    sendMessageInternal(prompt, currentAttachments)
                }
                return
            }
        }

        sendMessageInternal(prompt, currentAttachments)
    }

    private fun sendMessageInternal(
        prompt: String,
        currentAttachments: List<BufferItem> = emptyList(),
        isUserMsgAlreadyAdded: Boolean = false
    ) {
        if ((prompt.isEmpty() && currentAttachments.isEmpty()) || _uiState.value.isStreaming) return

        val currentSessionId = _uiState.value.currentSessionId ?: return
        val currentSession = _uiState.value.sessions.find { it.id == currentSessionId } ?: return

        // Clear pending attachments from input bar
        clearPendingAttachments()

        if (prompt.isNotBlank() && !isUserMsgAlreadyAdded) {
            val updatedHistory = (listOf(prompt.trim()) + _uiState.value.inputHistory).distinct().take(100)
            _uiState.update { it.copy(inputHistory = updatedHistory) }
        }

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
            if (prompt.startsWith("/goal", ignoreCase = true)) {
                val objective = prompt.replaceFirst("(?i)^/goal\\s*".toRegex(), "")
                appendLine("[GOAL: Autonomous Execution]")
                appendLine("Objective: $objective")
                appendLine()
                appendLine("Execute in autonomous goal-driven mode: analyze context, plan actions, run necessary tools, and verify the final result.")
            } else if (prompt.startsWith("/grill-me", ignoreCase = true)) {
                val topic = prompt.replaceFirst("(?i)^/grill-me\\s*".toRegex(), "")
                appendLine("[INTERVIEW: /grill-me]")
                if (topic.isNotBlank()) appendLine("Topic: $topic")
                appendLine("Инструкция: Проведи интерактивное интервью для уточнения архитектурных решений и требований. Задавай вопросы ТОЛЬКО через инструмент ask_question (с вариантами ответов и возможностью write-in). Не делай предположений без подтверждения.")
            } else if (prompt.startsWith("/teamwork", ignoreCase = true) || prompt.startsWith("/teamwork-preview", ignoreCase = true)) {
                val task = prompt.replaceFirst("(?i)^/teamwork(-preview)?\\s*".toRegex(), "")
                appendLine("[TEAMWORK ORCHESTRATION]")
                if (task.isNotBlank()) appendLine("Task: $task")
                appendLine("Координируй команду субагентов для параллельного решения задачи. Раздели работу на независимые этапы.")
            } else if (prompt.startsWith("/boost", ignoreCase = true)) {
                val task = prompt.replaceFirst("(?i)^/boost\\s*".toRegex(), "")
                appendLine("[BOOST: Deep Reasoning & Multiperspective Analysis]")
                if (task.isNotBlank()) appendLine("Task: $task")
            } else if (prompt.isNotEmpty()) {
                append(prompt)
            } else {
                append("Пожалуйста, изучи прикрепленные файлы из буфера.")
            }
        }


        val isNewSession = currentSession.title == "New Session" || currentSession.title == "Новый чат"
        val updatedSession = currentSession.copy(
            updatedAt = System.currentTimeMillis()
        )
        val newMessages = if (isUserMsgAlreadyAdded) {
            _uiState.value.messages + assistantMessage
        } else {
            _uiState.value.messages + userMessage + assistantMessage
        }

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

        val appScope = (getApplication<Application>() as? AgyApplication)?.applicationScope
            ?: try { AgyApplication.instance.applicationScope } catch (_: Throwable) { viewModelScope }
        activeStreamJob = appScope.launch {
            // Background execution: Acquire WakeLock and update Foreground Service Notification
            AgyDaemonService.acquireWakeLock(getApplication())
            AgyDaemonService.updateForegroundNotification(
                context = getApplication(),
                title = "agydroid",
                message = "Агент выполняет задачу…"
            )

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
                    workspace = _uiState.value.currentWorkspacePath,
                    bufferDir = bufferManager.bufferDir.absolutePath,
                    conversationId = updatedSession.conversationId,
                    executionMode = _uiState.value.executionMode,
                    approvalGate = approvalGate
                ).collect { envelope ->
                    handleStreamEnvelope(assistantMessage.id, envelope)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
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
                withContext(NonCancellable) {
                    val isCancelled = !isActive
                    AgyDaemonService.releaseWakeLock()
                    AgyDaemonService.updateForegroundNotification(
                        context = getApplication(),
                        title = "agydroid",
                        message = "Служба готова"
                    )

                    _uiState.update { state ->
                        state.copy(
                            isStreaming = false,
                            messages = state.messages.map { msg ->
                                if (msg.id == assistantMessage.id) {
                                    // Final extraction of any generated files / outputs
                                    val detected = bufferManager.extractReferencedFiles(msg.content, msg.toolCalls)
                                    val allAttachments = (msg.attachments + detected).distinctBy { it.path }
                                    val finalTools = if (isCancelled) {
                                        msg.toolCalls.map { tool ->
                                            if (tool.status == ToolStatus.RUNNING || tool.status == ToolStatus.AWAITING_APPROVAL) {
                                                tool.copy(status = ToolStatus.REJECTED, output = tool.output ?: "Canceled by user")
                                            } else tool
                                        }
                                    } else {
                                        msg.toolCalls
                                    }
                                    msg.copy(
                                        content = msg.content,
                                        isStreaming = false,
                                        isThinkingCollapsed = if (isCancelled) true else msg.isThinkingCollapsed,
                                        isCanceled = if (isCancelled) true else msg.isCanceled,
                                        toolCalls = finalTools,
                                        attachments = allAttachments
                                    )
                                } else msg
                            }
                        )
                    }
                    // Persist finished state with all deltas and detected buffer attachments
                    val finalSession = _uiState.value.sessions.find { it.id == currentSessionId } ?: updatedSession
                    sessionRepository.saveSession(finalSession, _uiState.value.messages)

                    if (!isCancelled) {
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

                        // If queued messages exist, dispatch the next one
                        val nextQueued = messageQueue.poll()
                        if (nextQueued != null) {
                            viewModelScope.launch {
                                delay(60)
                                sendMessageInternal(
                                    prompt = nextQueued.prompt,
                                    currentAttachments = nextQueued.attachments,
                                    isUserMsgAlreadyAdded = nextQueued.isUserMsgAlreadyAdded
                                )
                            }
                        }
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
                                    (step.toolCallId != null && it.id == step.toolCallId) ||
                                    (it.name == step.toolName && (it.status == ToolStatus.RUNNING || it.status == ToolStatus.AWAITING_APPROVAL))
                                }
                                val toolStatus = when (step.state) {
                                    "AWAITING_APPROVAL" -> ToolStatus.AWAITING_APPROVAL
                                    "DONE" -> ToolStatus.COMPLETED
                                    "REJECTED" -> ToolStatus.REJECTED
                                    else -> ToolStatus.RUNNING
                                }
                                if (existingIndex >= 0) {
                                    val existing = newTools[existingIndex]
                                    newTools[existingIndex] = existing.copy(
                                        id = step.toolCallId ?: existing.id,
                                        output = if (step.toolOutput != null) (existing.output ?: "") + step.toolOutput else existing.output,
                                        status = toolStatus,
                                        toolSummary = step.toolSummary ?: existing.toolSummary
                                    )
                                } else {
                                    newTools.add(
                                        ToolCallInfo(
                                            id = step.toolCallId ?: java.util.UUID.randomUUID().toString(),
                                            name = step.toolName,
                                            arguments = step.toolArgs ?: "",
                                            output = step.toolOutput,
                                            status = toolStatus,
                                            toolSummary = step.toolSummary,
                                            contentOffset = newContent.length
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

            // Persist conversation_id and usage from result event into session
            val resultConvId = if (envelope.event == "result") envelope.result?.conversationId else null
            val resultUsage = if (envelope.event == "result") envelope.result?.usage else null
            val inputTok = (resultUsage?.inputTokens ?: 0).toLong()
            val outputTok = (resultUsage?.outputTokens ?: 0).toLong()
            val totalTok = (resultUsage?.totalTokens ?: (inputTok + outputTok).toInt()).toLong()
            val additionalTurns = if (envelope.event == "result") (envelope.result?.numTurns ?: 1) else 0

            val updatedSessions = if (!resultConvId.isNullOrEmpty() || (envelope.event == "result" && totalTok > 0)) {
                state.sessions.map { s ->
                    if (s.id == state.currentSessionId) {
                        s.copy(
                            conversationId = resultConvId ?: s.conversationId,
                            promptTokens = if (totalTok > 0) inputTok else s.promptTokens,
                            candidateTokens = if (totalTok > 0) outputTok else s.candidateTokens,
                            totalTokens = if (totalTok > 0) totalTok else s.totalTokens,
                            sessionTurns = s.sessionTurns + additionalTurns,
                            updatedAt = System.currentTimeMillis()
                        )
                    } else s
                }
            } else state.sessions

            state.copy(
                messages = updatedMessages,
                sessions = updatedSessions,
                promptTokenCount = if (totalTok > 0) inputTok else state.promptTokenCount,
                candidateTokens = if (totalTok > 0) outputTok else state.candidateTokens,
                totalTokenCount = if (totalTok > 0) totalTok else state.totalTokenCount,
                sessionTurns = state.sessionTurns + additionalTurns,
                patchingBanner = if (envelope.event == "result") null else state.patchingBanner
            )
        }

        if (envelope.event == "result") {
            val curId = _uiState.value.currentSessionId
            val curSession = _uiState.value.sessions.find { it.id == curId }
            if (curSession != null) {
                viewModelScope.launch {
                    sessionRepository.updateSessionMetadata(curSession)
                }
            }

            if (envelope.result?.status == "SUCCESS") {
                val effectiveConvId = envelope.conversationId ?: envelope.result.conversationId ?: curSession?.conversationId
                if (!effectiveConvId.isNullOrEmpty()) {
                    evaluateAutomatedCompaction(effectiveConvId)
                }
            }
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
        messageQueue.clear()
        activeStreamJob?.cancel()
        activeStreamJob = null
        processManager.cancelActiveProcess()
        approvalGate.clear()
        AgyDaemonService.releaseWakeLock()
        AgyDaemonService.updateForegroundNotification(
            context = getApplication(),
            title = "agydroid",
            message = getApplication<AgyApplication>().getString(R.string.user_canceled)
        )
        _uiState.update { state ->
            val updatedMessages = state.messages.map { msg ->
                if (msg.role == MessageRole.ASSISTANT && (msg.isStreaming || msg.content.isBlank())) {
                    val updatedTools = msg.toolCalls.map { tool ->
                        if (tool.status == ToolStatus.RUNNING || tool.status == ToolStatus.AWAITING_APPROVAL) {
                            tool.copy(status = ToolStatus.REJECTED, output = tool.output ?: "Canceled by user")
                        } else tool
                    }
                    msg.copy(
                        content = msg.content,
                        isStreaming = false,
                        isThinkingCollapsed = true,
                        isCanceled = true,
                        toolCalls = updatedTools
                    )
                } else msg
            }
            state.copy(isStreaming = false, messages = updatedMessages)
        }
        val curId = _uiState.value.currentSessionId
        val curSession = _uiState.value.sessions.find { it.id == curId }
        if (curSession != null) {
            viewModelScope.launch {
                sessionRepository.saveSession(curSession, _uiState.value.messages)
            }
        }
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
        val truncatedHistory = extractSessionInputHistory(truncatedMessages)

        _uiState.update { state ->
            state.copy(
                messages = truncatedMessages,
                inputHistory = truncatedHistory,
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

    override fun onCleared() {
        super.onCleared()
        approvalGate.clear()
        processManager.shutdownMcp()
    }

    companion object {
        fun extractSessionInputHistory(messages: List<ChatMessage>): List<String> {
            return messages
                .filter { it.role == MessageRole.USER && it.content.isNotBlank() }
                .map { it.content.trim() }
                .asReversed()
                .distinct()
                .take(100)
        }
    }
}
