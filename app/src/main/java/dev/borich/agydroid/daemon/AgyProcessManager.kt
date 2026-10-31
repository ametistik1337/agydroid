package dev.borich.agydroid.daemon

import android.util.Log
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.EffortLevel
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
    private val cloudClient: AgyCloudCodeClient = AgyCloudCodeClient(),
    private val agentEngine: NativeAgentEngine = NativeAgentEngine(cloudClient)
) {

    companion object {
        private const val TAG = "AgyProcessManager"
        const val DEFAULT_BINARY_PATH = "internal:cloudcode"
        const val LINKER_PATH = ""
        const val WRAPPER_SCRIPT = ""
        const val HOME_DIR = "/data/local/tmp/agy_home"
        const val DBUS_SOCK = ""
        const val SSL_CERT = ""

        // Authoritative fallback models from Antigravity backend
        val FALLBACK_MODELS = listOf(
            ModelOption("gemini-3.8-flash", "Gemini 3.8 Flash", "Агент с настраиваемым уровнем рассуждений", supportsEffort = true),
            ModelOption("gemini-3.8-pro", "Gemini 3.8 Pro", "Продвинутая модель для сложных инженерных задач", supportsEffort = true),
            ModelOption("claude-3-5-sonnet", "Claude 3.5 Sonnet", "Anthropic агентская модель для кодинга", supportsEffort = false),
            ModelOption("claude-3-7-sonnet", "Claude 3.7 Sonnet", "Anthropic флагманская гибридная модель", supportsEffort = false)
        )

        const val EVENT_PATCHING   = "eligibility_patching"
        const val EVENT_PATCHED_OK = "eligibility_patched"
        const val EVENT_PATCH_FAIL = "eligibility_patch_failed"
    }

    suspend fun checkRootAvailable(): Boolean = withContext(Dispatchers.IO) {
        try {
            Shell.isAppGrantedRoot() == true || Shell.getShell().isRoot
        } catch (e: Exception) {
            Log.e(TAG, "Error checking root access", e)
            false
        }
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
            val filteredApi = AgyCloudCodeClient.filterAndSortModels(apiModels)
            val combined = (filteredApi + FALLBACK_MODELS).distinctBy { it.id }
            AgyCloudCodeClient.filterAndSortModels(combined)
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

    fun streamPrompt(
        prompt: String,
        binaryPath: String = DEFAULT_BINARY_PATH,
        model: String = "gemini-3.8-flash-medium",
        effort: EffortLevel = EffortLevel.MEDIUM,
        workspace: String = "/data/local/tmp/workspace",
        bufferDir: String? = null,
        conversationId: String? = null,
        autoRetryOnEligibility: Boolean = true
    ): Flow<StreamOutputEnvelope> {
        val effectiveWorkspace = bufferDir ?: workspace
        return agentEngine.streamPrompt(
            prompt = prompt,
            model = model,
            effort = effort,
            workspace = effectiveWorkspace,
            conversationId = conversationId
        ).flowOn(Dispatchers.IO)
    }
}
