package dev.borich.agydroid.daemon

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.model.ModelOption
import kotlinx.coroutines.Dispatchers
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
            return lower.startsWith("tab_jump") ||
                    lower.startsWith("chat_") ||
                    lower.startsWith("audio_") ||
                    lower.startsWith("mquery_") ||
                    lower.contains("tab_jump") ||
                    lower.contains("mquery")
        }

        fun getModelRelevanceRank(id: String, displayName: String = ""): Int? {
            val lowerId = id.lowercase()
            val lowerName = displayName.lowercase()

            // 1. Gemini 3.8 Flash (High, Medium, Low)
            if ((lowerId.contains("3.8") && lowerId.contains("flash")) ||
                (lowerName.contains("3.8") && lowerName.contains("flash")) ||
                lowerId.startsWith("gemini-3.8")) {
                return when {
                    lowerId.contains("high") || lowerName.contains("high") -> 10
                    lowerId.contains("medium") || lowerId.contains("med") || lowerName.contains("medium") -> 11
                    lowerId.contains("low") || lowerName.contains("low") -> 12
                    else -> 13
                }
            }

            // 2. Gemini 3 Flash
            if ((lowerId.contains("gemini-3-flash") || lowerId.contains("gemini-3.0-flash") ||
                 lowerName.contains("gemini 3 flash") || lowerName.contains("gemini 3.0 flash")) &&
                !lowerId.contains("3.8") && !lowerName.contains("3.8")) {
                return 20
            }

            // 3. Gemini 2.5 Flash Thinking
            if ((lowerId.contains("2.5") && (lowerId.contains("flash") || lowerId.contains("thinking"))) ||
                (lowerName.contains("2.5") && (lowerName.contains("flash") || lowerName.contains("thinking")))) {
                return 30
            }

            // 4. Claude Sonnet 4.6 (Thinking)
            if (lowerId.contains("sonnet") || lowerName.contains("sonnet")) {
                return 40
            }

            // 5. Claude Opus 4.6 (Thinking)
            if (lowerId.contains("opus") || lowerName.contains("opus")) {
                return 50
            }

            // 6. GPT-OSS 120B (Medium)
            if (lowerId.contains("gpt-oss") || lowerName.contains("gpt-oss") || lowerName.contains("gpt oss") || lowerId.contains("120b")) {
                return 60
            }

            return null
        }

        fun cleanDisplayName(id: String, rawDisplayName: String): String {
            val lowerId = id.lowercase()
            val lowerName = rawDisplayName.lowercase()
            if (rawDisplayName.isNotBlank() && rawDisplayName != id && !lowerName.startsWith("gemini-") && !lowerName.startsWith("claude-")) {
                return rawDisplayName
            }
            return when {
                lowerId.contains("3.8") && lowerId.contains("high") -> "Gemini 3.8 Flash (High)"
                lowerId.contains("3.8") && (lowerId.contains("med") || lowerId.contains("medium")) -> "Gemini 3.8 Flash (Medium)"
                lowerId.contains("3.8") && lowerId.contains("low") -> "Gemini 3.8 Flash (Low)"
                lowerId.contains("3.8") -> "Gemini 3.8 Flash"
                lowerId.contains("gemini-3") || lowerId.contains("gemini-3.0") -> "Gemini 3 Flash"
                lowerId.contains("2.5") -> "Gemini 2.5 Flash Thinking"
                lowerId.contains("sonnet") -> "Claude Sonnet 4.6 (Thinking)"
                lowerId.contains("opus") -> "Claude Opus 4.6 (Thinking)"
                lowerId.contains("gpt-oss") || lowerId.contains("120b") -> "GPT-OSS 120B (Medium)"
                else -> rawDisplayName.ifBlank { id }
            }
        }

        fun filterAndSortModels(models: List<ModelOption>): List<ModelOption> {
            val list = mutableListOf<ModelOption>()
            val hasGemini38 = models.any { it.id.contains("3.8") }
            if (hasGemini38) {
                list.add(ModelOption("gemini-3.8-flash", "Gemini 3.8 Flash", "Флагманский агент с настраиваемым уровнем рассуждений", supportsEffort = true))
            }
            if (models.any { it.id.contains("gemini-3-flash") || it.id.contains("gemini-3.0-flash") }) {
                list.add(ModelOption("gemini-3-flash", "Gemini 3 Flash", "Быстрая мультимодальная модель", supportsEffort = false))
            }
            if (models.any { it.id.contains("2.5") }) {
                list.add(ModelOption("gemini-2.5-flash-thinking", "Gemini 2.5 Flash Thinking", "Модель с глубокими рассуждениями", supportsEffort = false))
            }
            if (models.any { it.id.contains("sonnet") }) {
                list.add(ModelOption("claude-sonnet-4-6", "Claude Sonnet 4.6 (Thinking)", "Anthropic агентская модель", supportsEffort = false))
            }
            if (models.any { it.id.contains("opus") }) {
                list.add(ModelOption("claude-opus-4-6-thinking", "Claude Opus 4.6 (Thinking)", "Глубокая архитектурная модель", supportsEffort = false))
            }
            if (models.any { it.id.contains("gpt-oss") || it.id.contains("120b") }) {
                list.add(ModelOption("gpt-oss-120b-medium", "GPT-OSS 120B (Medium)", "Открытая базовая агентская модель", supportsEffort = false))
            }
            return if (list.isNotEmpty()) list else AgyProcessManager.FALLBACK_MODELS
        }
    }

    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedAccessToken: String? = null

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
        data class ToolCall(
            val id: String,
            val name: String,
            val argsJson: String,
            val thoughtSignature: String? = null
        ) : SseEvent
        data class Finished(val finishReason: String?, val promptTokens: Int, val candidateTokens: Int) : SseEvent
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

        try {
            val response = httpClient.newCall(req).execute()
            if (!response.isSuccessful) {
                val errBody = response.body?.string() ?: ""
                emit(SseEvent.Error("Cloud Code API HTTP ${response.code}: $errBody"))
                return@flow
            }

            val source = response.body?.byteStream() ?: run {
                emit(SseEvent.Error("Empty response stream from Cloud Code API"))
                return@flow
            }

            val reader = BufferedReader(InputStreamReader(source))
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line?.trim() ?: continue
                if (l.isEmpty() || !l.startsWith("data: ")) continue

                val jsonStr = l.substring(6).trim()
                if (jsonStr == "[DONE]") break

                try {
                    val root = JsonParser.parseString(jsonStr).asJsonObject
                    val respObj = root.getAsJsonObject("response") ?: continue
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
                                }
                            }
                        }

                        if (!finishReason.isNullOrBlank()) {
                            val usage = respObj.getAsJsonObject("usageMetadata")
                            val promptTok = usage?.get("promptTokenCount")?.asInt ?: 0
                            val candTok = usage?.get("candidatesTokenCount")?.asInt ?: 0
                            emit(SseEvent.Finished(finishReason, promptTok, candTok))
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Error parsing SSE chunk: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "SSE streaming exception", e)
            emit(SseEvent.Error("Connection error: ${e.message}"))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Получить каталог доступных моделей через v1internal:fetchAvailableModels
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

                val modelsList = mutableListOf<ModelOption>()
                if (root.has("models") && root.get("models").isJsonObject) {
                    val modelsObj = root.getAsJsonObject("models")
                    for ((modelId, modelVal) in modelsObj.entrySet()) {
                        val mObj = modelVal.asJsonObject
                        val rawName = mObj.get("displayName")?.asString ?: modelId
                        val description = mObj.get("description")?.asString ?: "Google Cloud Code model"
                        val displayName = cleanDisplayName(modelId, rawName)
                        modelsList.add(ModelOption(id = modelId, displayName = displayName, description = description))
                    }
                }
                filterAndSortModels(modelsList)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch models from Cloud Code API", e)
            emptyList()
        }
    }

    /**
     * Получить сводку квот пользователя через v1internal:retrieveUserQuotaSummary
     */
    suspend fun retrieveUserQuota(): Pair<String, String> = withContext(Dispatchers.IO) {
        val token = getValidAccessToken() ?: return@withContext Pair("—", "—")
        try {
            val req = Request.Builder()
                .url(QUOTA_URL)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", USER_AGENT)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Pair("—", "—")
                val body = resp.body?.string() ?: return@withContext Pair("—", "—")
                val root = JsonParser.parseString(body).asJsonObject

                var geminiPct = "100%"
                var nonGeminiPct = "100%"

                val groups = root.getAsJsonArray("groups")
                if (groups != null) {
                    for (g in groups) {
                        val gObj = g.asJsonObject
                        val title = gObj.get("displayName")?.asString ?: ""
                        val buckets = gObj.getAsJsonArray("buckets") ?: continue
                        for (b in buckets) {
                            val bObj = b.asJsonObject
                            val frac = bObj.get("remainingFraction")?.asDouble ?: 1.0
                            val disabled = bObj.get("disabled")?.asBoolean ?: false
                            val pctVal = if (disabled) 0 else (frac * 100).toInt().coerceIn(0, 100)
                            val pctStr = "$pctVal%"
                            if (title.contains("Gemini", ignoreCase = true)) {
                                geminiPct = pctStr
                            } else {
                                nonGeminiPct = pctStr
                            }
                        }
                    }
                }
                Pair(geminiPct, nonGeminiPct)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to retrieve quota", e)
            Pair("—", "—")
        }
    }
}
