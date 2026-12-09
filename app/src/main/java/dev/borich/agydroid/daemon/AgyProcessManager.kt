package dev.borich.agydroid.daemon

import android.util.Log
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.ModelOption
import dev.borich.agydroid.model.StreamOutputEnvelope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Менеджер агентского рантайма Antigravity.
 * Работает в нативном режиме (Native Google Cloud Code Engine):
 * прямое подключение к Cloud Code SSE API, агентский цикл и исполнение shell-команд через libsu.
 */
class AgyProcessManager(
    val accountManager: AgyAccountManager = AgyAccountManager(),
    val cloudClient: AgyCloudCodeClient = AgyCloudCodeClient(accountManager),
    val mcpClientManager: dev.borich.agydroid.mcp.McpClientManager = dev.borich.agydroid.mcp.McpClientManager(),
    val agentEngine: NativeAgentEngine = NativeAgentEngine(cloudClient, null, mcpClientManager),
    val subagentEventBus: dev.borich.agydroid.daemon.subagents.SubagentEventBus = dev.borich.agydroid.daemon.subagents.SubagentEventBus(),
    val subagentManager: dev.borich.agydroid.daemon.subagents.SubagentManager = dev.borich.agydroid.daemon.subagents.DefaultSubagentManager(
        eventBus = subagentEventBus,
        runner = dev.borich.agydroid.daemon.subagents.SubagentTaskRunner(
            eventBus = subagentEventBus,
            executor = dev.borich.agydroid.daemon.subagents.DefaultNativeSubagentExecutor { agentEngine }
        )
    ),
    val scheduleManager: dev.borich.agydroid.daemon.scheduler.ScheduleManager = dev.borich.agydroid.daemon.scheduler.DefaultScheduleManager()
) {

    init {
        agentEngine.subagentManager = subagentManager
        agentEngine.scheduleManager = scheduleManager
    }

    suspend fun initializeMcp(context: android.content.Context? = null) = withContext(Dispatchers.IO) {
        mcpClientManager.initializeFromConfig(context)
    }

    fun shutdownMcp() {
        mcpClientManager.close()
    }

    companion object {
        private const val TAG = "AgyProcessManager"
        const val DEFAULT_BINARY_PATH = "internal:cloudcode"
        const val LINKER_PATH = ""
        const val WRAPPER_SCRIPT = ""
        const val HOME_DIR = "/data/local/tmp/agy_home"
        const val DBUS_SOCK = ""
        const val SSL_CERT = ""

        val FALLBACK_MODELS = listOf(
            ModelOption(
                id = "gemini-4-hydrogen",
                displayName = "Gemini 4 Hydrogen",
                description = "Google DeepMind быстрая мультимодальная модель",
                supportsEffort = true,
                isNotice = false,
                isUnavailable = false,
                supportedEfforts = listOf("low", "medium", "high", "xhigh")
            ),
            ModelOption(
                id = "gemini-4-neon",
                displayName = "Gemini 4 Neon",
                description = "Google DeepMind модель с глубокими рассуждениями",
                supportsEffort = true,
                isNotice = false,
                isUnavailable = false,
                supportedEfforts = listOf("low", "medium", "high", "xhigh")
            ),
            ModelOption(
                id = "gemini-4-carbon",
                displayName = "Gemini 4 Carbon",
                description = "Google DeepMind флагманская модель",
                supportsEffort = true,
                isNotice = false,
                isUnavailable = false,
                supportedEfforts = listOf("low", "medium", "high")
            ),
            ModelOption(
                id = "claude-opus-5-5",
                displayName = "Claude Opus 5.5",
                description = "Anthropic флагманская reasoning-модель максимальной мощности",
                supportsEffort = true,
                isNotice = true,
                isUnavailable = false,
                supportedEfforts = listOf("low", "medium", "high")
            ),
            ModelOption(
                id = "claude-sonnet-5-5",
                displayName = "Claude Sonnet 5.5",
                description = "Anthropic адаптивная reasoning-модель для кодинга",
                supportsEffort = true,
                isNotice = true,
                isUnavailable = false,
                supportedEfforts = listOf("low", "medium", "high")
            )
        )

        const val DEFAULT_MODEL_ID = "gemini-4-hydrogen-medium"

        const val EVENT_PATCHING   = "eligibility_patching"
        const val EVENT_PATCHED_OK = "eligibility_patched"
        const val EVENT_PATCH_FAIL = "eligibility_patch_failed"
    }

    suspend fun checkRootAvailable(): Boolean = withContext(Dispatchers.IO) {
        dev.borich.agydroid.root.RootShellManager.detectRoot(forceRefresh = true).isGranted
    }

    suspend fun getRootStatus(): dev.borich.agydroid.root.RootStatus = withContext(Dispatchers.IO) {
        dev.borich.agydroid.root.RootShellManager.detectRoot(forceRefresh = false)
    }

    suspend fun checkBinaryExists(binaryPath: String = DEFAULT_BINARY_PATH): Boolean = withContext(Dispatchers.IO) {
        // Нативный движок встроен прямо в приложение
        true
    }

    suspend fun getBinaryVersion(binaryPath: String = DEFAULT_BINARY_PATH): String = withContext(Dispatchers.IO) {
        "2.22.0 (Native CloudCode)"
    }

    suspend fun checkWrapperExists(): Boolean = withContext(Dispatchers.IO) {
        true
    }

    suspend fun ensureDaemonsRunning() = withContext(Dispatchers.IO) {
        // Никаких вспомогательных демонов Termux/Python не требуется
    }

    private fun getModelsCacheFile(): java.io.File? {
        return try {
            java.io.File(dev.borich.agydroid.AgyApplication.instance.filesDir, "models_cache.json")
        } catch (_: Throwable) {
            null
        }
    }

    fun loadCachedOrFallbackModels(): List<ModelOption> {
        val file = getModelsCacheFile() ?: return FALLBACK_MODELS
        if (!file.exists()) return FALLBACK_MODELS
        return try {
            val json = file.readText()
            val type = object : com.google.gson.reflect.TypeToken<List<ModelOption>>() {}.type
            val parsed: List<ModelOption>? = com.google.gson.Gson().fromJson(json, type)
            if (!parsed.isNullOrEmpty()) parsed else FALLBACK_MODELS
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load cached models", e)
            FALLBACK_MODELS
        }
    }

    private fun saveCachedModels(models: List<ModelOption>) {
        val file = getModelsCacheFile() ?: return
        try {
            file.writeText(com.google.gson.Gson().toJson(models))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save cached models", e)
        }
    }

    fun getDefaultModelId(): String {
        return cloudClient.defaultAgentModelId ?: DEFAULT_MODEL_ID
    }

    suspend fun fetchAvailableModels(binaryPath: String = DEFAULT_BINARY_PATH): List<ModelOption> = withContext(Dispatchers.IO) {
        try {
            val apiModels = cloudClient.fetchAvailableModels()
            if (apiModels.isNotEmpty()) {
                saveCachedModels(apiModels)
                apiModels
            } else {
                loadCachedOrFallbackModels()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching models from CloudCode client", e)
            loadCachedOrFallbackModels()
        }
    }

    suspend fun ensureBinaryPatched(binaryPath: String = DEFAULT_BINARY_PATH): Boolean {
        // В нативном клиенте гео-чеки отсутствуют
        return true
    }

    fun cancelActiveProcess() {
        // Отмена активного запроса при остановке службы
    }

    fun rewindConversation(conversationId: String?, remainingMessages: List<ChatMessage>) {
        if (!conversationId.isNullOrEmpty()) {
            agentEngine.syncHistoryFromMessages(conversationId, remainingMessages)
        }
    }

    fun truncateConversation(conversationId: String?, maxItems: Int) {
        if (!conversationId.isNullOrEmpty()) {
            agentEngine.truncateConversation(conversationId, maxItems)
        }
    }

    fun clearConversation(conversationId: String?) {
        if (!conversationId.isNullOrEmpty()) {
            agentEngine.clearConversation(conversationId)
        }
    }

    suspend fun generateTitle(prompt: String): String? = withContext(Dispatchers.IO) {
        try {
            cloudClient.generateConversationTitle(prompt)
        } catch (e: Exception) {
            Log.e(TAG, "Error generating title via specialized model", e)
            null
        }
    }

    suspend fun retrieveUserQuota(accountEmail: String? = null): Pair<String, String> = withContext(Dispatchers.IO) {
        cloudClient.retrieveUserQuota(accountEmail)
    }

    fun streamPrompt(
        prompt: String,
        attachments: List<BufferItem> = emptyList(),
        binaryPath: String = DEFAULT_BINARY_PATH,
        model: String = DEFAULT_MODEL_ID,
        effort: EffortLevel = EffortLevel.MEDIUM,
        workspace: String = "/agents",
        bufferDir: String? = null,
        conversationId: String? = null,
        autoRetryOnEligibility: Boolean = true,
        executionMode: ExecutionMode = ExecutionMode.AUTO,
        approvalGate: ToolApprovalGate? = null
    ): Flow<StreamOutputEnvelope> {
        val effectiveWorkspace = workspace.ifBlank { bufferDir ?: "/agents" }
        return agentEngine.streamPrompt(
            prompt = prompt,
            attachments = attachments,
            model = model,
            effort = effort,
            workspace = effectiveWorkspace,
            bufferDir = bufferDir,
            conversationId = conversationId,
            executionMode = executionMode,
            approvalGate = approvalGate
        ).flowOn(Dispatchers.IO)
    }
}
