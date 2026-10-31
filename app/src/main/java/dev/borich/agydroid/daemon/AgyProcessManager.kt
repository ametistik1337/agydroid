package dev.borich.agydroid.daemon

import android.util.Log
import com.topjohnwu.superuser.Shell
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
            ModelOption("gemini-3.8-flash-high", "Gemini 3.8 Flash (High)", "High reasoning effort agent"),
            ModelOption("gemini-3.8-flash-medium", "Gemini 3.8 Flash (Medium)", "Balanced latency & capabilities"),
            ModelOption("gemini-3.8-flash-low", "Gemini 3.8 Flash (Low)", "Ultra-fast low overhead agent"),
            ModelOption("gemini-3-flash", "Gemini 3 Flash", "Fast frontier multimodal model"),
            ModelOption("gemini-2.5-flash-thinking", "Gemini 2.5 Flash Thinking", "Frontier reasoning model"),
            ModelOption("claude-sonnet-4-6", "Claude Sonnet 4.6 (Thinking)", "Anthropic advanced agent model"),
            ModelOption("claude-opus-4-6-thinking", "Claude Opus 4.6 (Thinking)", "Deep architectural reasoning"),
            ModelOption("gpt-oss-120b-medium", "GPT-OSS 120B (Medium)", "Open foundation agent model")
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

    fun streamPrompt(
        prompt: String,
        binaryPath: String = DEFAULT_BINARY_PATH,
        model: String = "gemini-3.8-flash-high",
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
