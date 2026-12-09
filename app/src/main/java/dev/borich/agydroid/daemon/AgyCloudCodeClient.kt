package dev.borich.agydroid.daemon

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.model.ModelOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class AgyCloudCodeClient(
    private val accountManager: AgyAccountManager = AgyAccountManager()
) {

    companion object {
        private const val TAG = "AgyCloudCodeClient"
        const val BASE_URL = "https://daily-cloudcode-pa.googleapis.com"
        const val STREAM_URL = "$BASE_URL/v1internal:streamGenerateContent?alt=sse"
        const val MODELS_URL = "$BASE_URL/v1internal:fetchAvailableModels"
        const val QUOTA_URL = "$BASE_URL/v1internal:retrieveUserQuotaSummary"
        const val OAUTH_TOKEN_URL = "https://oauth2.googleapis.com/token"

        const val CLIENT_ID = "1071006060591-tmhssin2h21lcre235vtolojh4g403ep.apps.googleusercontent.com"
        const val CLIENT_SECRET = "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"
        const val DEFAULT_PROJECT = "aicode-consumers"
        const val USER_AGENT = "antigravity/2.22.0"

        fun isInternalOrService(modelId: String): Boolean {
            val lower = modelId.lowercase()
            return lower.startsWith("tab_") ||
                    lower.startsWith("chat_") ||
                    lower.startsWith("audio_") ||
                    lower.startsWith("mquery_") ||
                    lower.startsWith("exp_") ||
                    lower.startsWith("code-") ||
                    lower.contains("tab_jump") ||
                    lower.contains("mquery") ||
                    lower.contains("image") ||
                    lower.contains("imagen") ||
                    lower.contains("nano-banana") ||
                    lower.contains("proactive-observer") ||
                    lower.contains("flash-lite") ||
                    lower.contains("2.5") ||
                    lower.contains("2-5") ||
                    lower.contains("1.5") ||
                    lower.contains("1-5") ||
                    lower.contains("legacy") ||
                    lower.contains("embedding")
        }

        fun getModelRelevanceRank(id: String, displayName: String = ""): Int {
            val lowerId = id.lowercase()
            val lowerName = displayName.lowercase()

            if (lowerId.contains("argon") || lowerName.contains("argon")) return 99
            if (lowerId.contains("3.8") && lowerId.contains("flash")) return 1
            if (lowerId.contains("sonnet")) return 2
            if (lowerId.contains("opus")) return 3
            if (lowerId.contains("gpt-oss") || lowerId.contains("120b")) return 4
            if (lowerId.contains("flash-image")) return 5
            return 10
        }

        fun cleanDisplayName(id: String, rawDisplayName: String): String {
            val lowerId = id.lowercase()
            val lowerName = rawDisplayName.lowercase()
            return when {
                lowerId.contains("argon") || lowerName.contains("argon") -> "Gemini 4 Argon"
                lowerId.contains("sonnet") -> "Claude Sonnet 4.6 (Thinking)"
                lowerId.contains("opus") -> "Claude Opus 4.6 (Thinking)"
                lowerId.contains("gpt-oss") || lowerId.contains("120b") -> "GPT-OSS 120B (Medium)"
                lowerId.contains("flash-image") -> "Gemini 3.1 Flash Image"
                lowerId.contains("3.8") && lowerId.contains("flash") -> "Gemini 3.8 Flash"
                else -> rawDisplayName.ifBlank { id }
            }
        }

        fun sortModels(models: List<ModelOption>): List<ModelOption> {
            return models.sortedWith(
                compareBy<ModelOption> { if (it.isUnavailable) 1 else 0 }
                    .thenBy { getModelRelevanceRank(it.id, it.displayName) }
                    .thenBy { it.displayName }
            )
        }

        fun filterAndSortModels(models: List<ModelOption>): List<ModelOption> {
            val nonInternal = models.filterNot { isInternalOrService(it.id) }
            val cleaned = if (nonInternal.isEmpty()) {
                AgyProcessManager.FALLBACK_MODELS
            } else {
                nonInternal
            }
            return sortModels(cleaned.distinctBy { it.id })
        }
    }

    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedAccessToken: String? = null

    fun invalidateTokenCache() {
        cachedAccessToken = null
    }

    @Volatile
    var activeTitleModel: String? = null
        private set

    @Volatile
    var activeImageGenModel: String? = null
        private set

    @Volatile
    var defaultAgentModelId: String? = null
        private set

    /**
     * Получить валидный access token с автоматическим обновлением через refresh token.
     */
    suspend fun getValidAccessToken(): String? = withContext(Dispatchers.IO) {
        val (accessToken, refreshToken) = accountManager.getActiveTokens()
        if (!accessToken.isNullOrBlank() && testTokenValid(accessToken)) {
            cachedAccessToken = accessToken
            return@withContext accessToken
        }

        if (!refreshToken.isNullOrBlank()) {
            val refreshed = refreshAccessToken(refreshToken)
            if (!refreshed.isNullOrBlank()) {
                cachedAccessToken = refreshed
                accountManager.updateActiveAccessToken(refreshed)
                return@withContext refreshed
            }
        }

        cachedAccessToken ?: accessToken
    }

    private fun testTokenValid(token: String): Boolean {
        // Quick check with models endpoint or quota
        return try {
            val req = Request.Builder()
                .url(MODELS_URL)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", USER_AGENT)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun refreshAccessToken(refreshToken: String): String? = withContext(Dispatchers.IO) {
        try {
            val body = FormBody.Builder()
                .add("client_id", CLIENT_ID)
                .add("client_secret", CLIENT_SECRET)
                .add("refresh_token", refreshToken)
                .add("grant_type", "refresh_token")
                .build()

            val req = Request.Builder()
                .url(OAUTH_TOKEN_URL)
                .post(body)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.e(TAG, "Failed to refresh token: HTTP ${resp.code}")
                    return@withContext null
                }
                val respStr = resp.body?.string() ?: return@withContext null
                val json = JsonParser.parseString(respStr).asJsonObject
                json.get("access_token")?.asString
            }
        } catch (e: Exception) {
            Log.e(TAG, "OAuth refresh exception", e)
            null
        }
    }

    sealed interface SseEvent {
        data class TextDelta(val text: String) : SseEvent
        data class ThoughtDelta(val thought: String) : SseEvent
        data class ImageDelta(val mimeType: String, val base64Data: String) : SseEvent
        data class ToolCall(
            val id: String,
            val name: String,
            val argsJson: String,
            val thoughtSignature: String? = null
        ) : SseEvent
        data class UsageUpdate(
            val promptTokens: Long,
            val candidateTokens: Long,
            val totalTokens: Long
        ) : SseEvent
        data class Finished @JvmOverloads constructor(
            val finishReason: String?,
            val promptTokens: Long,
            val candidateTokens: Long,
            val totalTokens: Long = promptTokens + candidateTokens
        ) : SseEvent {
            constructor(finishReason: String?, promptTokens: Int, candidateTokens: Int) : this(
                finishReason = finishReason,
                promptTokens = promptTokens.toLong(),
                candidateTokens = candidateTokens.toLong(),
                totalTokens = (promptTokens + candidateTokens).toLong()
            )
        }
        data class Error(val message: String) : SseEvent
    }

    /**
     * Потоковый запрос к Google Cloud Code v1internal:streamGenerateContent?alt=sse
     */
    fun streamGenerateContent(
        model: String,
        contents: List<JsonObject>,
        tools: JsonArray? = null,
        systemInstruction: String? = null,
        project: String = DEFAULT_PROJECT
    ): Flow<SseEvent> = flow {
        val token = getValidAccessToken()
        if (token.isNullOrBlank()) {
            emit(SseEvent.Error("No valid Google OAuth token found. Please add or select an account."))
            return@flow
        }

        val innerRequest = JsonObject().apply {
            val contentsArray = JsonArray()
            contents.forEach { contentsArray.add(it) }
            add("contents", contentsArray)

            if (!systemInstruction.isNullOrBlank()) {
                val sysObj = JsonObject().apply {
                    val parts = JsonArray()
                    parts.add(JsonObject().apply { addProperty("text", systemInstruction) })
                    add("parts", parts)
                }
                add("systemInstruction", sysObj)
            }

            if (tools != null && tools.size() > 0) {
                add("tools", tools)
            }
        }

        val topPayload = JsonObject().apply {
            addProperty("project", project)
            addProperty("model", model)
            add("request", innerRequest)
        }

        val bodyStr = gson.toJson(topPayload)
        val req = Request.Builder()
            .url(STREAM_URL)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", USER_AGENT)
            .post(bodyStr.toRequestBody("application/json".toMediaType()))
            .build()

        val call = httpClient.newCall(req)
        try {
            val response = call.execute()
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string() ?: ""
                    emit(SseEvent.Error("Cloud Code API HTTP ${resp.code}: $errBody"))
                    return@flow
                }

                val source = resp.body?.byteStream() ?: run {
                    emit(SseEvent.Error("Empty response stream from Cloud Code API"))
                    return@flow
                }

                val reader = BufferedReader(InputStreamReader(source))
                var line: String?
                var lastPromptTokens = 0L
                var lastCandidateTokens = 0L
                var lastTotalTokens = 0L
                while (reader.readLine().also { line = it } != null) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val l = line?.trim() ?: continue
                    if (l.isEmpty() || !l.startsWith("data: ")) continue

                    val jsonStr = l.substring(6).trim()
                    if (jsonStr == "[DONE]") break

                    try {
                        val root = JsonParser.parseString(jsonStr).asJsonObject
                        val respObj = root.getAsJsonObject("response") ?: continue

                        // Continuous token accounting from usageMetadata (Milestone 4 / F14)
                        val usage = respObj.getAsJsonObject("usageMetadata")
                        if (usage != null) {
                            val pTok = usage.get("promptTokenCount")?.asLong ?: 0L
                            val cTok = usage.get("candidatesTokenCount")?.asLong ?: 0L
                            val tTok = usage.get("totalTokenCount")?.asLong ?: (pTok + cTok)
                            lastPromptTokens = pTok
                            lastCandidateTokens = cTok
                            lastTotalTokens = tTok
                            emit(SseEvent.UsageUpdate(pTok, cTok, tTok))
                        }

                        val candidates = respObj.getAsJsonArray("candidates")
                        if (candidates != null && candidates.size() > 0) {
                            val candidate = candidates[0].asJsonObject
                            val finishReason = candidate.get("finishReason")?.asString
                            val content = candidate.getAsJsonObject("content")
                            if (content != null) {
                                val parts = content.getAsJsonArray("parts")
                                if (parts != null) {
                                    for (p in parts) {
                                        val partObj = p.asJsonObject
                                        // 1. Text delta
                                        if (partObj.has("text")) {
                                            val t = partObj.get("text").asString
                                            if (!t.isNullOrEmpty()) {
                                                emit(SseEvent.TextDelta(t))
                                            }
                                        }
                                        // 2. Thought delta (Extended thinking / Chain of Thought)
                                        if (partObj.has("thought")) {
                                            val th = partObj.get("thought").asString
                                            if (!th.isNullOrEmpty()) {
                                                emit(SseEvent.ThoughtDelta(th))
                                            }
                                        }
                                        // 3. Tool call / Function call
                                        if (partObj.has("functionCall")) {
                                            val fc = partObj.getAsJsonObject("functionCall")
                                            val fnName = fc.get("name")?.asString ?: ""
                                            val fnId = fc.get("id")?.asString ?: "call_${System.currentTimeMillis()}"
                                            val args = fc.get("args")
                                            val argsJson = if (args != null) gson.toJson(args) else "{}"
                                            val thoughtSig = partObj.get("thoughtSignature")?.asString
                                            emit(
                                                SseEvent.ToolCall(
                                                    id = fnId,
                                                    name = fnName,
                                                    argsJson = argsJson,
                                                    thoughtSignature = thoughtSig
                                                )
                                            )
                                        }
                                        // 4. Inline image data (Gemini native image generation / gemini-3.1-flash-image)
                                        if (partObj.has("inlineData")) {
                                            val inline = partObj.getAsJsonObject("inlineData")
                                            val mime = inline.get("mimeType")?.asString ?: "image/jpeg"
                                            val b64 = inline.get("data")?.asString ?: ""
                                            if (b64.isNotEmpty()) {
                                                emit(SseEvent.ImageDelta(mime, b64))
                                            }
                                        }
                                    }
                                }
                            }

                            if (!finishReason.isNullOrBlank()) {
                                emit(SseEvent.Finished(finishReason, lastPromptTokens, lastCandidateTokens, lastTotalTokens))
                            }
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        Log.w(TAG, "Error parsing SSE chunk: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "SSE streaming exception", e)
            emit(SseEvent.Error("Connection error: ${e.message}"))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Потоковый запрос к Google Cloud Code с поддержкой протокола Continuation (streamGenerateContentWithContinuationFromCCPA).
     * При получении finishReason == "MAX_TOKENS" и continuationToken автоматически запрашивает следующий сегмент ответа.
     */
    fun streamGenerateContentWithContinuation(
        model: String,
        contents: List<JsonObject>,
        tools: JsonArray? = null,
        systemInstruction: String? = null,
        project: String = DEFAULT_PROJECT,
        maxContinuationAttempts: Int = 10
    ): Flow<SseEvent> = flow {
        var currentToken: String? = null
        var legIndex = 0
        var totalPromptTokens = 0L
        var totalCandidateTokens = 0L
        var shouldContinue = true

        while (shouldContinue && legIndex < maxContinuationAttempts) {
            legIndex++
            var nextContinuationToken: String? = null
            var legFinishReason: String? = null

            val innerRequest = JsonObject().apply {
                val contentsArray = JsonArray()
                contents.forEach { contentsArray.add(it) }
                add("contents", contentsArray)

                if (!systemInstruction.isNullOrBlank()) {
                    val sysObj = JsonObject().apply {
                        val parts = JsonArray()
                        parts.add(JsonObject().apply { addProperty("text", systemInstruction) })
                        add("parts", parts)
                    }
                    add("systemInstruction", sysObj)
                }

                if (tools != null && tools.size() > 0) {
                    add("tools", tools)
                }

                if (!currentToken.isNullOrBlank()) {
                    addProperty("continuationToken", currentToken)
                }
            }

            val topPayload = JsonObject().apply {
                addProperty("project", project)
                addProperty("model", model)
                add("request", innerRequest)
            }

            val authToken = getValidAccessToken()
            if (authToken.isNullOrBlank()) {
                emit(SseEvent.Error("No valid Google OAuth token found. Please add or select an account."))
                return@flow
            }

            val bodyStr = gson.toJson(topPayload)
            val req = Request.Builder()
                .url(STREAM_URL)
                .addHeader("Authorization", "Bearer $authToken")
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", USER_AGENT)
                .post(bodyStr.toRequestBody("application/json".toMediaType()))
                .build()

            var legPromptTokens = 0L
            var legCandidateTokens = 0L
            var legTotalTokens = 0L

            val call = httpClient.newCall(req)
            val callSucceeded = try {
                val response = call.execute()
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        val errBody = resp.body?.string() ?: ""
                        emit(SseEvent.Error("Cloud Code API HTTP ${resp.code}: $errBody"))
                        return@flow
                    }

                    val source = resp.body?.byteStream() ?: run {
                        emit(SseEvent.Error("Empty response stream from Cloud Code API"))
                        return@flow
                    }

                    val reader = BufferedReader(InputStreamReader(source))
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val l = line?.trim() ?: continue
                        if (l.isEmpty() || !l.startsWith("data: ")) continue
                        val jsonStr = l.substring(6).trim()
                        if (jsonStr == "[DONE]") break

                        try {
                            val root = JsonParser.parseString(jsonStr).asJsonObject
                            val respObj = root.getAsJsonObject("response") ?: continue

                            val usage = respObj.getAsJsonObject("usageMetadata")
                            if (usage != null) {
                                val pTok = usage.get("promptTokenCount")?.asLong ?: 0L
                                val cTok = usage.get("candidatesTokenCount")?.asLong ?: 0L
                                val tTok = usage.get("totalTokenCount")?.asLong ?: (pTok + cTok)
                                legPromptTokens = pTok
                                legCandidateTokens = cTok
                                legTotalTokens = tTok
                                emit(SseEvent.UsageUpdate(totalPromptTokens + pTok, totalCandidateTokens + cTok, totalPromptTokens + totalCandidateTokens + tTok))
                            }

                            val candidates = respObj.getAsJsonArray("candidates")
                            if (candidates != null && candidates.size() > 0) {
                                val candidate = candidates[0].asJsonObject
                                val cTok = candidate.get("continuationToken")?.asString
                                    ?: candidate.get("continuation_token")?.asString
                                if (!cTok.isNullOrBlank()) {
                                    nextContinuationToken = cTok
                                }

                                val finishReason = candidate.get("finishReason")?.asString
                                if (!finishReason.isNullOrBlank()) {
                                    legFinishReason = finishReason
                                }

                                val content = candidate.getAsJsonObject("content")
                                if (content != null) {
                                    val parts = content.getAsJsonArray("parts")
                                    if (parts != null) {
                                        for (p in parts) {
                                            val partObj = p.asJsonObject
                                            if (partObj.has("text")) {
                                                val t = partObj.get("text").asString
                                                if (!t.isNullOrEmpty()) {
                                                    emit(SseEvent.TextDelta(t))
                                                }
                                            }
                                            if (partObj.has("thought")) {
                                                val th = partObj.get("thought").asString
                                                if (!th.isNullOrEmpty()) {
                                                    emit(SseEvent.ThoughtDelta(th))
                                                }
                                            }
                                            if (partObj.has("functionCall")) {
                                                val fc = partObj.getAsJsonObject("functionCall")
                                                val fnName = fc.get("name")?.asString ?: ""
                                                val fnId = fc.get("id")?.asString ?: "call_${System.currentTimeMillis()}"
                                                val args = fc.get("args")
                                                val argsJson = if (args != null) gson.toJson(args) else "{}"
                                                val thoughtSig = partObj.get("thoughtSignature")?.asString
                                                emit(
                                                    SseEvent.ToolCall(
                                                        id = fnId,
                                                        name = fnName,
                                                        argsJson = argsJson,
                                                        thoughtSignature = thoughtSig
                                                    )
                                                )
                                            }
                                            if (partObj.has("inlineData")) {
                                                val inline = partObj.getAsJsonObject("inlineData")
                                                val mime = inline.get("mimeType")?.asString ?: "image/jpeg"
                                                val b64 = inline.get("data")?.asString ?: ""
                                                if (b64.isNotEmpty()) {
                                                    emit(SseEvent.ImageDelta(mime, b64))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (pe: Exception) {
                            if (pe is kotlinx.coroutines.CancellationException) throw pe
                            Log.w(TAG, "Error parsing continuation SSE event: ${pe.message}")
                        }
                    }
                    true
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emit(SseEvent.Error("Network error during continuation leg $legIndex: ${e.message}"))
                false
            }

            if (!callSucceeded) {
                return@flow
            }

            totalPromptTokens += legPromptTokens
            totalCandidateTokens += legCandidateTokens

            if (legFinishReason == "MAX_TOKENS" && !nextContinuationToken.isNullOrBlank()) {
                currentToken = nextContinuationToken
                shouldContinue = true
                Log.i(TAG, "CloudCode Continuation: Leg $legIndex reached MAX_TOKENS. Opening leg ${legIndex + 1}")
            } else {
                shouldContinue = false
                val finalFinish = legFinishReason ?: "STOP"
                emit(SseEvent.Finished(finalFinish, totalPromptTokens, totalCandidateTokens, totalPromptTokens + totalCandidateTokens))
            }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Получить каталог доступных моделей через v1internal:fetchAvailableModels.
     * Фильтрует модели изображений, автодополнения, поиска, транскрибации, deprecated,
     * disabled и internal-тестбеды точно по правилам agy.
     */
    suspend fun fetchAvailableModels(): List<ModelOption> = withContext(Dispatchers.IO) {
        val token = getValidAccessToken() ?: return@withContext emptyList()
        try {
            val req = Request.Builder()
                .url(MODELS_URL)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", USER_AGENT)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val body = resp.body?.string() ?: return@withContext emptyList()
                val root = JsonParser.parseString(body).asJsonObject

                val excludedIds = mutableSetOf<String>()
                val exclusionKeys = listOf(
                    "tabModelIds",
                    "commandModelIds",
                    "mqueryModelIds",
                    "imageGenerationModelIds",
                    "webSearchModelIds",
                    "commitMessageModelIds",
                    "audioTranscriptionModelIds",
                    "deprecatedModelIds"
                )
                for (key in exclusionKeys) {
                    if (!root.has(key)) continue
                    val elem = root.get(key)
                    if (elem.isJsonArray) {
                        for (el in elem.asJsonArray) {
                            if (el.isJsonPrimitive) {
                                excludedIds.add(el.asString.trim().removePrefix("models/"))
                            }
                        }
                    } else if (elem.isJsonObject) {
                        for (k in elem.asJsonObject.keySet()) {
                            excludedIds.add(k.trim().removePrefix("models/"))
                        }
                    }
                }

                if (root.has("defaultAgentModelId") && root.get("defaultAgentModelId").isJsonPrimitive) {
                    defaultAgentModelId = root.get("defaultAgentModelId").asString.trim().removePrefix("models/")
                }
                if (root.has("commandModelIds") && root.get("commandModelIds").isJsonArray) {
                    val cmdArr = root.getAsJsonArray("commandModelIds")
                    if (cmdArr.size() > 0 && cmdArr[0].isJsonPrimitive) {
                        activeTitleModel = cmdArr[0].asString.trim().removePrefix("models/")
                    }
                }
                if (root.has("imageGenerationModelIds") && root.get("imageGenerationModelIds").isJsonArray) {
                    val imgArr = root.getAsJsonArray("imageGenerationModelIds")
                    if (imgArr.size() > 0 && imgArr[0].isJsonPrimitive) {
                        activeImageGenModel = imgArr[0].asString.trim().removePrefix("models/")
                    }
                }

                val orderedSortIds = mutableListOf<String>()
                if (root.has("agentModelSorts") && root.get("agentModelSorts").isJsonArray) {
                    for (el in root.getAsJsonArray("agentModelSorts")) {
                        if (el.isJsonPrimitive) {
                            orderedSortIds.add(el.asString.trim().removePrefix("models/"))
                        } else if (el.isJsonObject) {
                            val sortObj = el.asJsonObject
                            if (sortObj.has("groups") && sortObj.get("groups").isJsonArray) {
                                for (grp in sortObj.getAsJsonArray("groups")) {
                                    if (grp.isJsonObject && grp.asJsonObject.has("modelIds") && grp.asJsonObject.get("modelIds").isJsonArray) {
                                        for (mId in grp.asJsonObject.getAsJsonArray("modelIds")) {
                                            if (mId.isJsonPrimitive) {
                                                orderedSortIds.add(mId.asString.trim().removePrefix("models/"))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val allowedSortSet = orderedSortIds.toSet()
                val allowedBaseSet = orderedSortIds.map { dev.borich.agydroid.model.stripEffortSuffix(it) }.toSet()
                val sortOrderMap = mutableMapOf<String, Int>()
                orderedSortIds.forEachIndexed { idx, sId ->
                    sortOrderMap.putIfAbsent(sId, idx)
                    val base = dev.borich.agydroid.model.stripEffortSuffix(sId)
                    sortOrderMap.putIfAbsent(base, idx)
                }

                data class GroupedMeta(val displayName: String?, val efforts: List<String>)
                val groupedMetaMap = mutableMapOf<String, GroupedMeta>()
                if (root.has("groupedModels") && root.get("groupedModels").isJsonObject) {
                    for ((gId, gVal) in root.getAsJsonObject("groupedModels").entrySet()) {
                        if (!gVal.isJsonObject) continue
                        val gObj = gVal.asJsonObject
                        val gName = gObj.get("displayName")?.asString?.trim()?.takeIf { it.isNotBlank() }
                        val efforts = mutableListOf<String>()
                        if (gObj.has("supportedThinkingLevels") && gObj.get("supportedThinkingLevels").isJsonArray) {
                            for (lvl in gObj.getAsJsonArray("supportedThinkingLevels")) {
                                if (lvl.isJsonObject) {
                                    lvl.asJsonObject.get("thinkingSuffix")?.asString?.trim()?.lowercase()?.let {
                                        if (it.isNotBlank()) efforts.add(it)
                                    }
                                }
                            }
                        }
                        groupedMetaMap[gId.trim().removePrefix("models/")] = GroupedMeta(gName, efforts)
                    }
                }

                data class RawModelEntry(
                    val id: String,
                    val displayName: String,
                    val description: String,
                    val recommended: Boolean,
                    val quotaFraction: Double?
                )

                val rawEntries = mutableListOf<RawModelEntry>()

                fun collectModelEntry(id: String, mObj: JsonObject) {
                    val cleanId = id.removePrefix("models/").trim()
                    if (cleanId.isEmpty()) return
                    if (excludedIds.contains(cleanId)) return
                    if (isInternalOrService(cleanId)) return
                    if (mObj.get("isInternal")?.asBoolean == true) return
                    if (mObj.get("disabled")?.asBoolean == true) return

                    if (orderedSortIds.isNotEmpty()) {
                        val baseId = dev.borich.agydroid.model.stripEffortSuffix(cleanId)
                        if (!allowedSortSet.contains(cleanId) && !allowedBaseSet.contains(baseId)) return
                    }

                    val rawName = mObj.get("displayName")?.asString?.trim()
                        ?: mObj.get("name")?.asString?.trim()
                        ?: ""
                    if (rawName.equals("None", ignoreCase = true) || rawName.isBlank()) return

                    val desc = mObj.get("description")?.asString?.trim()?.takeIf { it.isNotBlank() }
                        ?: "Google Cloud Code model"
                    val recommended = mObj.get("recommended")?.asBoolean == true
                    val quotaFraction = mObj.getAsJsonObject("quotaInfo")?.get("remainingFraction")?.asDouble

                    rawEntries.add(
                        RawModelEntry(
                            id = cleanId,
                            displayName = rawName,
                            description = desc,
                            recommended = recommended,
                            quotaFraction = quotaFraction
                        )
                    )
                }

                if (root.has("models")) {
                    val modelsElem = root.get("models")
                    if (modelsElem.isJsonObject) {
                        for ((modelId, modelVal) in modelsElem.asJsonObject.entrySet()) {
                            if (modelVal.isJsonObject) {
                                collectModelEntry(modelId, modelVal.asJsonObject)
                            }
                        }
                    } else if (modelsElem.isJsonArray) {
                        for (elem in modelsElem.asJsonArray) {
                            if (elem.isJsonObject) {
                                val obj = elem.asJsonObject
                                val id = obj.get("id")?.asString
                                    ?: obj.get("name")?.asString
                                    ?: obj.get("modelId")?.asString
                                    ?: ""
                                if (id.isNotBlank()) collectModelEntry(id, obj)
                            }
                        }
                    }
                }

                if (root.has("availableModels") && root.get("availableModels").isJsonArray) {
                    for (elem in root.getAsJsonArray("availableModels")) {
                        if (elem.isJsonObject) {
                            val obj = elem.asJsonObject
                            val id = obj.get("id")?.asString
                                ?: obj.get("name")?.asString
                                ?: obj.get("modelId")?.asString
                                ?: ""
                            if (id.isNotBlank()) collectModelEntry(id, obj)
                        }
                    }
                }

                if (rawEntries.isEmpty()) return@withContext emptyList()

                // Collapse effort variants (-low, -medium, -high, -xhigh) into grouped ModelOptions
                val effortOrder = listOf("low", "medium", "high", "xhigh")
                val groupedByBase = LinkedHashMap<String, MutableList<RawModelEntry>>()
                for (entry in rawEntries) {
                    val baseId = dev.borich.agydroid.model.stripEffortSuffix(entry.id)
                    val hasEffortSuffix = baseId != entry.id || groupedMetaMap.containsKey(baseId)
                    val groupKey = if (hasEffortSuffix) baseId else entry.id
                    groupedByBase.getOrPut(groupKey) { mutableListOf() }.add(entry)
                }

                val collapsed = groupedByBase.map { (groupKey, variants) ->
                    val meta = groupedMetaMap[groupKey]
                    val extractedEfforts = variants.mapNotNull { v ->
                        when {
                            v.id.endsWith("-xhigh") -> "xhigh"
                            v.id.endsWith("-high") -> "high"
                            v.id.endsWith("-medium") -> "medium"
                            v.id.endsWith("-low") -> "low"
                            else -> null
                        }
                    }
                    val combinedEfforts = (meta?.efforts.orEmpty() + extractedEfforts)
                        .distinct()
                        .sortedBy { effortOrder.indexOf(it).let { idx -> if (idx == -1) 99 else idx } }

                    val first = variants.first()
                    val cleanName = meta?.displayName
                        ?: first.displayName
                            .replace(Regex("""\s*\((Low|Medium|High|XHigh|Max)\)\s*$""", RegexOption.IGNORE_CASE), "")
                            .trim()
                            .ifBlank { first.displayName }

                    val lowerId = groupKey.lowercase()
                    val isNotice = lowerId.contains("sonnet") || lowerId.contains("opus") || lowerId.contains("gpt-oss")
                    val badge = when {
                        variants.any { it.recommended } && (lowerId.contains("hydrogen") || lowerId.contains("opus")) -> "Recommended"
                        else -> null
                    }

                    ModelOption(
                        id = groupKey,
                        displayName = cleanName,
                        description = first.description,
                        supportsEffort = combinedEfforts.isNotEmpty(),
                        isNotice = isNotice,
                        isUnavailable = false,
                        badgeText = badge,
                        supportedEfforts = combinedEfforts
                    )
                }

                collapsed.sortedWith(
                    compareBy<ModelOption> { sortOrderMap[it.id] ?: Int.MAX_VALUE }
                        .thenBy { it.displayName }
                ).distinctBy { it.id }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch models from Cloud Code API", e)
            emptyList()
        }
    }

    /**
     * Получить сводку квот пользователя через v1internal:retrieveUserQuotaSummary
     */
    suspend fun retrieveUserQuota(accountEmail: String? = null): Pair<String, String> = withContext(Dispatchers.IO) {
        val targetEmail = accountEmail ?: accountManager.getActiveEmail()
        val token = if (!targetEmail.isNullOrBlank() && targetEmail != accountManager.getActiveEmail()) {
            val (access, refresh) = accountManager.getTokensForAccount(targetEmail)
            if (!access.isNullOrBlank() && testTokenValid(access)) {
                access
            } else if (!refresh.isNullOrBlank()) {
                val refreshed = refreshAccessToken(refresh)
                if (!refreshed.isNullOrBlank()) {
                    accountManager.updateAccountAccessToken(targetEmail, refreshed)
                }
                refreshed
            } else {
                null
            }
        } else {
            getValidAccessToken()
        } ?: return@withContext Pair("—", "—")
        try {
            val req = Request.Builder()
                .url(QUOTA_URL)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", USER_AGENT)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "retrieveUserQuota failed for $targetEmail: HTTP ${resp.code} ${resp.message}")
                    return@withContext Pair("—", "—")
                }
                val body = resp.body?.string() ?: return@withContext Pair("—", "—")
                val root = JsonParser.parseString(body).asJsonObject

                var gemini5h = dev.borich.agydroid.model.QuotaBucket("5 Hour", 100)
                var geminiWeekly = dev.borich.agydroid.model.QuotaBucket("Weekly", 100)
                var other5h = dev.borich.agydroid.model.QuotaBucket("5 Hour", 100)
                var otherWeekly = dev.borich.agydroid.model.QuotaBucket("Weekly", 100)

                val groups = root.getAsJsonArray("groups")
                if (groups != null) {
                    for (g in groups) {
                        val gObj = g.asJsonObject
                        val title = (gObj.get("displayName") ?: gObj.get("name"))?.asString?.lowercase() ?: ""
                        val isGemini = title.contains("gemini")
                        val buckets = gObj.getAsJsonArray("buckets") ?: continue
                        for (b in buckets) {
                            val bObj = b.asJsonObject
                            val bId = (bObj.get("bucketId") ?: bObj.get("id"))?.asString?.lowercase() ?: ""
                            val bDisp = (bObj.get("displayName") ?: bObj.get("name"))?.asString?.lowercase() ?: ""
                            val bWindow = bObj.get("window")?.asString?.lowercase() ?: ""
                            val disabled = bObj.get("disabled")?.asBoolean ?: false

                            val frac: Double = when {
                                bObj.has("remainingFraction") -> bObj.get("remainingFraction").asDouble
                                bObj.has("remaining_fraction") -> bObj.get("remaining_fraction").asDouble
                                bObj.has("remainingAmount") -> bObj.get("remainingAmount").asDouble
                                bObj.has("remaining_amount") -> bObj.get("remaining_amount").asDouble
                                disabled -> 0.0
                                else -> 1.0
                            }

                            val pctVal = if (disabled) {
                                0
                            } else {
                                val rawPct = frac * 100.0
                                when {
                                    rawPct <= 0.0 -> 0
                                    rawPct in 0.0..1.0 -> 1 // Fraction exists but < 1%, don't round down to 0%
                                    else -> kotlin.math.round(rawPct).toInt().coerceIn(0, 100)
                                }
                            }

                            val resetIso = (bObj.get("resetTime") ?: bObj.get("reset_time"))?.asString
                            val resetTimeStr = formatTimeUntil(resetIso)

                            val isWeekly = bId == "gemini-weekly" || bId == "3p-weekly" || bId.contains("weekly") || bDisp.contains("week") || bWindow.contains("week")

                            if (bId == "gemini-weekly") {
                                geminiWeekly = dev.borich.agydroid.model.QuotaBucket("Weekly", pctVal, resetTimeStr)
                            } else if (bId == "gemini-5h") {
                                gemini5h = dev.borich.agydroid.model.QuotaBucket("5 Hour", pctVal, resetTimeStr)
                            } else if (bId == "3p-weekly") {
                                otherWeekly = dev.borich.agydroid.model.QuotaBucket("Weekly", pctVal, resetTimeStr)
                            } else if (bId == "3p-5h") {
                                other5h = dev.borich.agydroid.model.QuotaBucket("5 Hour", pctVal, resetTimeStr)
                            } else if (isGemini) {
                                if (isWeekly) {
                                    geminiWeekly = dev.borich.agydroid.model.QuotaBucket("Weekly", pctVal, resetTimeStr)
                                } else {
                                    gemini5h = dev.borich.agydroid.model.QuotaBucket("5 Hour", pctVal, resetTimeStr)
                                }
                            } else {
                                if (isWeekly) {
                                    otherWeekly = dev.borich.agydroid.model.QuotaBucket("Weekly", pctVal, resetTimeStr)
                                } else {
                                    other5h = dev.borich.agydroid.model.QuotaBucket("5 Hour", pctVal, resetTimeStr)
                                }
                            }
                        }
                    }
                }

                val quotaDetails = dev.borich.agydroid.model.QuotaDetails(
                    gemini5h = gemini5h,
                    geminiWeekly = geminiWeekly,
                    other5h = other5h,
                    otherWeekly = otherWeekly
                )
                val geminiPct = "${geminiWeekly.percentage}%"
                val nonGeminiPct = "${otherWeekly.percentage}%"

                if (!targetEmail.isNullOrBlank()) {
                    accountManager.updateAccountQuota(targetEmail, geminiPct, nonGeminiPct, quotaDetails)
                }
                Pair(geminiPct, nonGeminiPct)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to retrieve quota", e)
            Pair("—", "—")
        }
    }

    private fun formatTimeUntil(resetIsoStr: String?): String {
        if (resetIsoStr.isNullOrBlank()) return ""
        return try {
            val instant = java.time.Instant.parse(resetIsoStr)
            val diffSec = java.time.Duration.between(java.time.Instant.now(), instant).seconds
            if (diffSec <= 0) return "0m"
            val days = diffSec / 86400
            val hours = (diffSec % 86400) / 3600
            val minutes = (diffSec % 3600) / 60
            val parts = mutableListOf<String>()
            if (days > 0) parts.add("${days}d")
            if (hours > 0) parts.add("${hours}h")
            if (minutes > 0 || parts.isEmpty()) parts.add("${minutes}m")
            parts.joinToString(" ")
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * Генерация семантического заголовка чата с помощью специальной легковесной модели
     * (command model из Cloud Code API или gemini-3.8-flash-low / gemini-flash-lite).
     */
    suspend fun generateConversationTitle(userPrompt: String): String? = withContext(Dispatchers.IO) {
        val token = getValidAccessToken() ?: return@withContext null

        // 1. Попытка вызвать официальный эндпоинт Cloud Code remote:generateConversationTitle
        try {
            val titleEndpoint = "$BASE_URL/v1internal/remote:generateConversationTitle"
            val reqBody = JsonObject().apply {
                addProperty("prompt", userPrompt)
            }
            val req = Request.Builder()
                .url(titleEndpoint)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", USER_AGENT)
                .post(gson.toJson(reqBody).toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string()
                    if (!body.isNullOrBlank()) {
                        val root = JsonParser.parseString(body).asJsonObject
                        if (root.has("title")) {
                            val title = root.get("title").asString.trim()
                            if (title.isNotEmpty()) return@withContext cleanTitle(title)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "remote:generateConversationTitle endpoint unreachable, using specialized title model", e)
        }

        // 2. Генерация через специализированную легковесную модель
        val titleModel = activeTitleModel ?: defaultAgentModelId ?: "gemini-3-flash"
        val systemPrompt = "You are an expert conversation title generator. Output ONLY a concise, natural, and descriptive title (3-5 words, max 40 characters) summarizing the user's intent. Do NOT use quotation marks, emojis, or markdown. Output in the exact same language as the user query."

        val userPart = JsonObject().apply {
            addProperty("text", userPrompt.take(1200))
        }
        val userContent = JsonObject().apply {
            addProperty("role", "user")
            val parts = JsonArray()
            parts.add(userPart)
            add("parts", parts)
        }

        val sb = StringBuilder()
        try {
            streamGenerateContent(
                model = titleModel,
                contents = listOf(userContent),
                systemInstruction = systemPrompt
            ).collect { event ->
                if (event is SseEvent.TextDelta) {
                    sb.append(event.text)
                }
            }
            val result = sb.toString().trim()
            if (result.isNotEmpty()) {
                return@withContext cleanTitle(result)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Specialized title model generation failed", e)
        }

        null
    }

    private fun cleanTitle(raw: String): String {
        return raw.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() }
            ?.replace("\"", "")
            ?.replace("'", "")
            ?.replace("«", "")
            ?.replace("»", "")
            ?.replace("**", "")
            ?.replace("*", "")
            ?.replace("`", "")
            ?.removePrefix("Title:")
            ?.removePrefix("title:")
            ?.removePrefix("Заголовок:")
            ?.removePrefix("Тема:")
            ?.trim()
            ?.take(40) ?: raw.take(40)
    }

    /**
     * Нативная генерация изображения через модель gemini-3.1-flash-image
     * в официальном Google Cloud Code streamGenerateContent API.
     */
    suspend fun generateImageNative(
        prompt: String,
        aspectRatio: String = "1:1"
    ): ByteArray = withContext(Dispatchers.IO) {
        val promptText = if (aspectRatio != "1:1" && !prompt.contains("aspect ratio", ignoreCase = true)) {
            "$prompt (aspect ratio: $aspectRatio)"
        } else {
            prompt
        }

        val contents = listOf(
            JsonObject().apply {
                addProperty("role", "user")
                val parts = JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", promptText) })
                }
                add("parts", parts)
            }
        )

        var resultBytes: ByteArray? = null
        var lastError: String? = null

        streamGenerateContent(
            model = activeImageGenModel ?: "gemini-3.1-flash-image",
            contents = contents,
            project = DEFAULT_PROJECT
        ).collect { event ->
            when (event) {
                is SseEvent.ImageDelta -> {
                    val clean = event.base64Data.trim().replace("\n", "").replace("\r", "")
                    resultBytes = try {
                        android.util.Base64.decode(clean, android.util.Base64.DEFAULT)
                    } catch (e: Exception) {
                        java.util.Base64.getDecoder().decode(clean)
                    }
                }
                is SseEvent.Error -> {
                    lastError = event.message
                }
                else -> {}
            }
        }

        resultBytes ?: throw IllegalStateException(lastError ?: "Не удалось получить изображение от модели gemini-3.1-flash-image")
    }

    /**
     * Генерация изображения: приоритетно через нативную модель Gemini (gemini-3.1-flash-image),
     * с автоматическим fallback на Imagen 3 API.
     */
    suspend fun generateImage(
        prompt: String,
        aspectRatio: String = "1:1"
    ): ByteArray = withContext(Dispatchers.IO) {
        // 1. Приоритет: Нативная модель Cloud Code gemini-3.1-flash-image
        try {
            return@withContext generateImageNative(prompt, aspectRatio)
        } catch (e: Exception) {
            Log.w(TAG, "Native gemini-3.1-flash-image generation failed, trying Imagen 3 fallback", e)
        }

        val token = getValidAccessToken()
            ?: throw IllegalStateException("Google OAuth токен не найден. Войдите в Google аккаунт в настройках.")

        val errors = mutableListOf<String>()

        // 2. Fallback через Imagen 3.0 API (generate-002 и fast-generate-001)
        val imagenEndpoints = listOf(
            "https://generativelanguage.googleapis.com/v1beta/models/imagen-3.0-generate-002:predict",
            "https://generativelanguage.googleapis.com/v1beta/models/imagen-3.0-fast-generate-001:predict"
        )

        for (endpoint in imagenEndpoints) {
            try {
                val payload = JsonObject().apply {
                    val instances = JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("prompt", prompt)
                        })
                    }
                    add("instances", instances)

                    val parameters = JsonObject().apply {
                        addProperty("sampleCount", 1)
                        addProperty("aspectRatio", aspectRatio)
                    }
                    add("parameters", parameters)
                }

                val req = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("User-Agent", USER_AGENT)
                    .post(gson.toJson(payload).toRequestBody("application/json".toMediaType()))
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val respStr = resp.body?.string() ?: ""
                    if (resp.isSuccessful) {
                        val root = JsonParser.parseString(respStr).asJsonObject
                        val predictions = root.getAsJsonArray("predictions")
                        if (predictions != null && predictions.size() > 0) {
                            val pred = predictions[0].asJsonObject
                            val b64 = pred.get("bytesBase64Encoded")?.asString
                                ?: pred.getAsJsonObject("image")?.get("imageBytes")?.asString
                                ?: pred.get("image")?.asString
                            if (!b64.isNullOrEmpty()) {
                                val cleanB64 = b64.trim().replace("\n", "").replace("\r", "")
                                val decoded = try {
                                    android.util.Base64.decode(cleanB64, android.util.Base64.DEFAULT)
                                } catch (e: Exception) {
                                    java.util.Base64.getDecoder().decode(cleanB64)
                                }
                                return@withContext decoded
                            }
                        }
                    } else {
                        Log.w(TAG, "Imagen API ($endpoint) error HTTP ${resp.code}: $respStr")
                        errors.add("Imagen HTTP ${resp.code}: ${respStr.take(200)}")
                    }
                    Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "Imagen API call failed for $endpoint", e)
                errors.add("${e.javaClass.simpleName}: ${e.message}")
            }
        }

        // 2. Fallback: Gemini multimodal generation (responseModalities IMAGE)
        val geminiEndpoints = listOf(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash-exp:generateContent",
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
        )

        for (endpoint in geminiEndpoints) {
            try {
                val geminiPayload = JsonObject().apply {
                    val contents = JsonArray().apply {
                        add(JsonObject().apply {
                            val parts = JsonArray().apply {
                                add(JsonObject().apply {
                                    addProperty("text", "Generate image: $prompt")
                                })
                            }
                            add("parts", parts)
                        })
                    }
                    add("contents", contents)

                    val genConfig = JsonObject().apply {
                        val modalities = JsonArray().apply {
                            add("IMAGE")
                            add("TEXT")
                        }
                        add("responseModalities", modalities)
                    }
                    add("generationConfig", genConfig)
                }

                val req = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("User-Agent", USER_AGENT)
                    .post(gson.toJson(geminiPayload).toRequestBody("application/json".toMediaType()))
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val respStr = resp.body?.string() ?: ""
                    if (resp.isSuccessful) {
                        val root = JsonParser.parseString(respStr).asJsonObject
                        val candidates = root.getAsJsonArray("candidates")
                        if (candidates != null && candidates.size() > 0) {
                            val parts = candidates[0].asJsonObject
                                .getAsJsonObject("content")
                                ?.getAsJsonArray("parts")
                            if (parts != null) {
                                for (p in parts) {
                                    val inlineData = p.asJsonObject.getAsJsonObject("inlineData")
                                    val dataB64 = inlineData?.get("data")?.asString
                                    if (!dataB64.isNullOrEmpty()) {
                                        val cleanB64 = dataB64.trim().replace("\n", "").replace("\r", "")
                                        val decoded = try {
                                            android.util.Base64.decode(cleanB64, android.util.Base64.DEFAULT)
                                        } catch (e: Exception) {
                                            java.util.Base64.getDecoder().decode(cleanB64)
                                        }
                                        return@withContext decoded
                                    }
                                }
                            }
                        }
                    } else {
                        Log.w(TAG, "Gemini fallback ($endpoint) error HTTP ${resp.code}: $respStr")
                        errors.add("Gemini HTTP ${resp.code}: ${respStr.take(200)}")
                    }
                    Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "Gemini multimodal fallback failed for $endpoint", e)
                errors.add("Gemini: ${e.message}")
            }
        }

        throw IllegalStateException(
            "Не удалось сгенерировать изображение через Imagen 3 / Gemini. Причина: ${errors.joinToString("; ")}"
        )
    }
}
