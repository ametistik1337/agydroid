package dev.borich.agydroid.daemon

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.ChatMessage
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
}
