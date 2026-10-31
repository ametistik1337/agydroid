package dev.borich.agydroid.daemon

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.SearchMatchTier
import dev.borich.agydroid.model.SessionSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Хранилище диалогов и сессий на диске устройства (files/sessions).
 * Общее для всех гугл аккаунтов. Сохраняет историю сообщений и метаданные сессий.
 */
class SessionRepository(context: Context) {
    private val TAG = "SessionRepository"
    private val sessionsDir = File(context.filesDir, "sessions").apply { mkdirs() }
    private val indexFile = File(sessionsDir, "sessions_index.json")
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val mutex = Mutex()

    suspend fun listSessions(): List<AgentSession> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                if (!indexFile.exists()) return@withContext emptyList()
                val json = indexFile.readText()
                val type = object : TypeToken<List<AgentSession>>() {}.type
                val list: List<AgentSession>? = gson.fromJson(json, type)
                list?.sortedByDescending { it.updatedAt } ?: emptyList()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read sessions index", e)
                emptyList()
            }
        }
    }

    suspend fun getMessages(sessionId: String): List<ChatMessage> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val file = File(sessionsDir, "$sessionId.json")
                if (!file.exists()) return@withContext emptyList()
                val json = file.readText()
                val type = object : TypeToken<List<ChatMessage>>() {}.type
                val messages: List<ChatMessage>? = gson.fromJson(json, type)
                messages?.map { msg ->
                    msg.copy(
                        toolCalls = msg.toolCalls ?: emptyList(),
                        attachments = msg.attachments ?: emptyList()
                    )
                } ?: emptyList()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read messages for session $sessionId", e)
                emptyList()
            }
        }
    }

    suspend fun saveSession(session: AgentSession, messages: List<ChatMessage>): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                // 1. Save messages list to session file
                val msgFile = File(sessionsDir, "${session.id}.json")
                msgFile.writeText(gson.toJson(messages))

                // 2. Update index
                val currentSessions = if (indexFile.exists()) {
                    val json = indexFile.readText()
                    val type = object : TypeToken<List<AgentSession>>() {}.type
                    gson.fromJson<List<AgentSession>>(json, type)?.toMutableList() ?: mutableListOf()
                } else {
                    mutableListOf()
                }

                val index = currentSessions.indexOfFirst { it.id == session.id }
                val updatedSession = session.copy(updatedAt = System.currentTimeMillis())
                if (index >= 0) {
                    currentSessions[index] = updatedSession
                } else {
                    currentSessions.add(0, updatedSession)
                }

                currentSessions.sortByDescending { it.updatedAt }
                indexFile.writeText(gson.toJson(currentSessions))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save session ${session.id}", e)
            }
            Unit
        }
    }

    suspend fun updateSessionMetadata(session: AgentSession): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                if (!indexFile.exists()) return@withLock
                val json = indexFile.readText()
                val type = object : TypeToken<List<AgentSession>>() {}.type
                val currentSessions = gson.fromJson<List<AgentSession>>(json, type)?.toMutableList() ?: return@withLock
                val index = currentSessions.indexOfFirst { it.id == session.id }
                if (index >= 0) {
                    currentSessions[index] = session
                    currentSessions.sortByDescending { it.updatedAt }
                    indexFile.writeText(gson.toJson(currentSessions))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update session metadata", e)
            }
            Unit
        }
    }

    suspend fun deleteSession(sessionId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val msgFile = File(sessionsDir, "$sessionId.json")
                if (msgFile.exists()) msgFile.delete()

                if (indexFile.exists()) {
                    val json = indexFile.readText()
                    val type = object : TypeToken<List<AgentSession>>() {}.type
                    val currentSessions = gson.fromJson<List<AgentSession>>(json, type)?.toMutableList() ?: mutableListOf()
                    val removed = currentSessions.removeAll { it.id == sessionId }
                    if (removed) {
                        indexFile.writeText(gson.toJson(currentSessions))
                    }
                }
                true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to delete session $sessionId", e)
                false
            }
        }
    }

    /**
     * Полнотекстовый поиск по сессиям и сообщениям с ранжированием по трем уровням:
     * 1) Название сессии (SearchMatchTier.TITLE)
     * 2) Сообщения пользователя (SearchMatchTier.USER)
     * 3) Ответы агента / модели (SearchMatchTier.ASSISTANT)
     */
    suspend fun searchSessions(query: String): List<SessionSearchResult> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return@withContext emptyList()

        val tokens = cleanQuery.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val sessions = listSessions()
        if (sessions.isEmpty()) return@withContext emptyList()

        val titleResults = mutableListOf<SessionSearchResult>()
        val userResults = mutableListOf<SessionSearchResult>()
        val assistantResults = mutableListOf<SessionSearchResult>()

        for (session in sessions) {
            // Приоритет 1: Совпадение в названии сессии
            val titleMatchesQuery = session.title.contains(cleanQuery, ignoreCase = true)
            val titleMatchesTokens = !titleMatchesQuery && tokens.isNotEmpty() && tokens.all { session.title.contains(it, ignoreCase = true) }
            val titleMatchesAnyToken = !titleMatchesQuery && !titleMatchesTokens && tokens.isNotEmpty() && tokens.any { session.title.contains(it, ignoreCase = true) }

            if (titleMatchesQuery || titleMatchesTokens || titleMatchesAnyToken) {
                val matchToken = when {
                    titleMatchesQuery -> cleanQuery
                    titleMatchesTokens -> tokens.firstOrNull { session.title.contains(it, ignoreCase = true) } ?: cleanQuery
                    else -> tokens.firstOrNull { session.title.contains(it, ignoreCase = true) } ?: cleanQuery
                }
                val snippetInfo = createSnippet(session.title, matchToken)
                titleResults.add(
                    SessionSearchResult(
                        sessionId = session.id,
                        sessionTitle = session.title,
                        tier = SearchMatchTier.TITLE,
                        messageId = null,
                        snippet = snippetInfo.snippet,
                        matchStart = snippetInfo.matchStart,
                        matchEnd = snippetInfo.matchEnd,
                        timestamp = session.updatedAt
                    )
                )
            }

            // Приоритет 2 и 3: Совпадения в сообщениях
            val messages = getMessages(session.id)
            for (msg in messages) {
                val contentMatchesQuery = msg.content.contains(cleanQuery, ignoreCase = true)
                val contentMatchesTokens = !contentMatchesQuery && tokens.isNotEmpty() && tokens.all { msg.content.contains(it, ignoreCase = true) }
                val contentMatchesAny = !contentMatchesQuery && !contentMatchesTokens && tokens.isNotEmpty() && tokens.any { msg.content.contains(it, ignoreCase = true) }

                val thinkingText = msg.thinking ?: ""
                val thinkingMatchesQuery = !contentMatchesQuery && !contentMatchesTokens && !contentMatchesAny && thinkingText.contains(cleanQuery, ignoreCase = true)
                val thinkingMatchesTokens = !contentMatchesQuery && !contentMatchesTokens && !contentMatchesAny && !thinkingMatchesQuery && tokens.isNotEmpty() && tokens.all { thinkingText.contains(it, ignoreCase = true) }
                val thinkingMatchesAny = !contentMatchesQuery && !contentMatchesTokens && !contentMatchesAny && !thinkingMatchesQuery && !thinkingMatchesTokens && tokens.isNotEmpty() && tokens.any { thinkingText.contains(it, ignoreCase = true) }

                val isMatched = contentMatchesQuery || contentMatchesTokens || contentMatchesAny ||
                        thinkingMatchesQuery || thinkingMatchesTokens || thinkingMatchesAny

                if (isMatched) {
                    val isContentMatch = contentMatchesQuery || contentMatchesTokens || contentMatchesAny
                    val sourceText = if (isContentMatch) msg.content else thinkingText
                    val matchToken = when {
                        isContentMatch && contentMatchesQuery -> cleanQuery
                        isContentMatch && contentMatchesTokens -> tokens.firstOrNull { sourceText.contains(it, ignoreCase = true) } ?: cleanQuery
                        isContentMatch && contentMatchesAny -> tokens.firstOrNull { sourceText.contains(it, ignoreCase = true) } ?: cleanQuery
                        thinkingMatchesQuery -> cleanQuery
                        else -> tokens.firstOrNull { sourceText.contains(it, ignoreCase = true) } ?: cleanQuery
                    }

                    val snippetInfo = createSnippet(sourceText, matchToken)
                    val result = SessionSearchResult(
                        sessionId = session.id,
                        sessionTitle = session.title,
                        tier = if (msg.role == MessageRole.USER) SearchMatchTier.USER else SearchMatchTier.ASSISTANT,
                        messageId = msg.id,
                        snippet = snippetInfo.snippet,
                        matchStart = snippetInfo.matchStart,
                        matchEnd = snippetInfo.matchEnd,
                        timestamp = msg.timestamp
                    )

                    if (msg.role == MessageRole.USER) {
                        userResults.add(result)
                    } else {
                        assistantResults.add(result)
                    }
                }
            }
        }

        // Внутри каждого уровня сортируем по дате (сначала свежие)
        titleResults.sortByDescending { it.timestamp }
        userResults.sortByDescending { it.timestamp }
        assistantResults.sortByDescending { it.timestamp }

        // Строгая ранжировка: 1) Названия -> 2) Пользователь -> 3) Ответы нейросети
        titleResults + userResults + assistantResults
    }

    private fun createSnippet(
        text: String,
        matchToken: String,
        maxContextBefore: Int = 25,
        maxContextAfter: Int = 45
    ): SnippetInfo {
        if (text.isBlank() || matchToken.isBlank()) {
            val s = text.take(70).replace(Regex("\\s+"), " ").trim()
            return SnippetInfo(s, -1, -1)
        }
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        val rawIndex = normalized.indexOf(matchToken, ignoreCase = true)
        if (rawIndex < 0) {
            val s = normalized.take(70)
            return SnippetInfo(s, -1, -1)
        }

        val start = (rawIndex - maxContextBefore).coerceAtLeast(0)
        val end = (rawIndex + matchToken.length + maxContextAfter).coerceAtMost(normalized.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < normalized.length) "…" else ""
        val snippet = prefix + normalized.substring(start, end) + suffix

        val matchStart = snippet.indexOf(matchToken, ignoreCase = true)
        val matchEnd = if (matchStart >= 0) matchStart + matchToken.length else -1

        return SnippetInfo(snippet, matchStart, matchEnd)
    }

    private data class SnippetInfo(
        val snippet: String,
        val matchStart: Int,
        val matchEnd: Int
    )
}
