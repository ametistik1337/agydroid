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

        // Authoritative models matching Cloud Code API and agy reverse catalog
        val FALLBACK_MODELS = listOf(
            ModelOption(
                id = "gemini-3.8-flash",
                displayName = "Gemini 3.8 Flash",
                description = "Google DeepMind мультимодальный агент с рассуждениями",
                supportsEffort = true,
                isNotice = false,
                isUnavailable = false
            ),
            ModelOption(
                id = "claude-sonnet-4-6",
                displayName = "Claude Sonnet 4.6 (Thinking)",
                description = "Anthropic адаптивная reasoning-модель для кодинга",
                supportsEffort = false,
                isNotice = true,
                isUnavailable = false
            ),
            ModelOption(
                id = "claude-opus-4-6-thinking",
                displayName = "Claude Opus 4.6 (Thinking)",
                description = "Anthropic флагманская reasoning-модель максимальной мощности",
                supportsEffort = false,
                isNotice = true,
                isUnavailable = false
            ),
            ModelOption(
                id = "gpt-oss-120b-medium",
                displayName = "GPT-OSS 120B (Medium)",
                description = "Открытая архитектура высокой плотности с reasoning",
                supportsEffort = false,
                isNotice = true,
                isUnavailable = false
            ),
            ModelOption(
                id = "gemini-4-argon",
                displayName = "Gemini 4 Argon",
                description = "Модель нового поколения в закрытом тестировании",
                supportsEffort = false,
                isNotice = false,
                isUnavailable = true
            )
        )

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

    suspend fun fetchAvailableModels(binaryPath: String = DEFAULT_BINARY_PATH): List<ModelOption> = withContext(Dispatchers.IO) {
        try {
            val apiModels = cloudClient.fetchAvailableModels()
            if (apiModels.isNotEmpty()) {
                apiModels
            } else {
                FALLBACK_MODELS
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching models from CloudCode client", e)
            FALLBACK_MODELS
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
        model: String = "gemini-3.8-flash-medium",
        effort: EffortLevel = EffortLevel.MEDIUM,
        workspace: String = "/data/local/tmp/workspace",
        bufferDir: String? = null,
        conversationId: String? = null,
        autoRetryOnEligibility: Boolean = true,
        executionMode: ExecutionMode = ExecutionMode.AUTO,
        approvalGate: ToolApprovalGate? = null
    ): Flow<StreamOutputEnvelope> {
        val effectiveWorkspace = workspace.ifBlank { bufferDir ?: "/sdcard" }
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
