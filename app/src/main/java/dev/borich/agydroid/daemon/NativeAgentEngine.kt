package dev.borich.agydroid.daemon

import android.os.Build
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.StreamInitData
import dev.borich.agydroid.model.StreamOutputEnvelope
import dev.borich.agydroid.model.StreamResult
import dev.borich.agydroid.model.StreamStepUpdate
import dev.borich.agydroid.model.StreamUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class NativeAgentEngine(
    private val client: AgyCloudCodeClient = AgyCloudCodeClient()
) {

    companion object {
        private const val TAG = "NativeAgentEngine"
        private const val MAX_TOOL_TURNS = 20

        private val SYSTEM_PROMPT = """
You are Antigravity (Agy), a powerful autonomous coding and engineering assistant running natively on an Android device.
Device Information:
- OS: Android (API ${Build.VERSION.SDK_INT}, Linux kernel)
- Architecture: aarch64
- Root Shell Access: Available via `su` (KernelSU / Magisk / libsu).

Guidelines:
- When asked to perform system actions, check system state, inspect files, or run tests, proactively call the provided tools (`run_command`, `read_file`, `write_file`, `list_dir`).
- You have root shell capabilities. You can execute Android commands such as `pm`, `am`, `input`, `logcat`, `dumpsys`, and inspect `/data/`.
- Provide concise, actionable, and clear answers.
""".trimIndent()
    }

    private val gson = Gson()
    private val conversationHistories = java.util.concurrent.ConcurrentHashMap<String, MutableList<JsonObject>>()

    fun truncateConversation(conversationId: String, maxItems: Int) {
        val history = conversationHistories[conversationId] ?: return
        synchronized(history) {
            while (history.size > maxItems && history.isNotEmpty()) {
                history.removeAt(history.size - 1)
            }
        }
    }

    fun clearConversation(conversationId: String) {
        conversationHistories.remove(conversationId)
    }

    fun syncHistoryFromMessages(conversationId: String, messages: List<ChatMessage>) {
        if (messages.isEmpty()) {
            conversationHistories.remove(conversationId)
            return
        }
        val history = mutableListOf<JsonObject>()
        for (msg in messages) {
            if (msg.role == MessageRole.USER) {
                if (msg.content.isNotEmpty()) {
                    history.add(JsonObject().apply {
                        addProperty("role", "user")
                        val parts = JsonArray().apply {
                            add(JsonObject().apply { addProperty("text", msg.content) })
                        }
                        add("parts", parts)
                    })
                }
            } else if (msg.role == MessageRole.ASSISTANT) {
                if (msg.content.isNotEmpty() || msg.safeToolCalls.isNotEmpty()) {
                    history.add(JsonObject().apply {
                        addProperty("role", "model")
                        val parts = JsonArray()
                        if (msg.content.isNotEmpty()) {
                            parts.add(JsonObject().apply { addProperty("text", msg.content) })
                        }
                        msg.safeToolCalls.forEach { tc ->
                            val fc = JsonObject().apply {
                                addProperty("name", tc.name)
                                add("args", try {
                                    JsonParser.parseString(tc.arguments).asJsonObject
                                } catch (e: Exception) { JsonObject() })
                            }
                            parts.add(JsonObject().apply { add("functionCall", fc) })
                        }
                        add("parts", parts)
                    })
                    if (msg.safeToolCalls.isNotEmpty()) {
                        val fnParts = JsonArray()
                        msg.safeToolCalls.forEach { tc ->
                            val fnObj = JsonObject().apply {
                                addProperty("name", tc.name)
                                val respObj = JsonObject().apply {
                                    addProperty("result", tc.output ?: "")
                                }
                                add("response", respObj)
                            }
                            fnParts.add(JsonObject().apply { add("functionResponse", fnObj) })
                        }
                        history.add(JsonObject().apply {
                            addProperty("role", "user")
                            add("parts", fnParts)
                        })
                    }
                }
            }
        }
        conversationHistories[conversationId] = java.util.Collections.synchronizedList(history)
    }

    private fun getToolDefinitions(): JsonArray {
        val toolsArray = JsonArray()
        val funcs = JsonArray()

        // 1. run_command
        funcs.add(JsonObject().apply {
            addProperty("name", "run_command")
            addProperty("description", "Execute a shell command on Android with root privileges (su/sh).")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("command", "STRING", "The shell command to execute.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("command") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 2. read_file
        funcs.add(JsonObject().apply {
            addProperty("name", "read_file")
            addProperty("description", "Read contents of a file on the device filesystem.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("path", "STRING", "Absolute path to the file.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("path") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 3. write_file
        funcs.add(JsonObject().apply {
            addProperty("name", "write_file")
            addProperty("description", "Write or create a file with the given contents.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("path", "STRING", "Absolute path to the file to create or overwrite.")
                    propsProperty("content", "STRING", "Full text content to write.")
                }
                add("properties", props)
                val req = JsonArray().apply {
                    add("path")
                    add("content")
                }
                add("required", req)
            }
            add("parameters", params)
        })

        // 4. list_dir
        funcs.add(JsonObject().apply {
            addProperty("name", "list_dir")
            addProperty("description", "List files and directories at the given path.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("path", "STRING", "Absolute path to the directory.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("path") }
                add("required", req)
            }
            add("parameters", params)
        })

        toolsArray.add(JsonObject().apply {
            add("functionDeclarations", funcs)
        })

        return toolsArray
    }

    private fun JsonObject.propsProperty(name: String, type: String, desc: String) {
        add(name, JsonObject().apply {
            addProperty("type", type)
            addProperty("description", desc)
        })
    }

    suspend fun executeTool(name: String, argsJson: String, defaultWorkspace: String): String = withContext(Dispatchers.IO) {
        try {
            val args = try {
                JsonParser.parseString(argsJson).asJsonObject
            } catch (e: Exception) {
                JsonObject()
            }

            when (name) {
                "run_command" -> {
                    val cmd = args.get("command")?.asString ?: return@withContext "Error: Missing 'command' argument"
                    val (stdout, stderr, exitCode) = try {
                        val shell = Shell.getShell()
                        if (shell.isRoot) {
                            val res = Shell.cmd(cmd).exec()
                            Triple(res.out.joinToString("\n"), res.err.joinToString("\n"), res.code)
                        } else {
                            val proc = ProcessBuilder("su", "-c", cmd).start()
                            val outText = proc.inputStream.bufferedReader().readText()
                            val errText = proc.errorStream.bufferedReader().readText()
                            val code = proc.waitFor()
                            Triple(outText, errText, code)
                        }
                    } catch (e: Exception) {
                        val res = Shell.cmd(cmd).exec()
                        Triple(res.out.joinToString("\n"), res.err.joinToString("\n"), res.code)
                    }

                    buildString {
                        if (stdout.isNotEmpty()) appendLine(stdout.trim())
                        if (stderr.isNotEmpty()) appendLine("stderr: ${stderr.trim()}")
                        append("exit code: $exitCode")
                    }.trim()
                }

                "read_file" -> {
                    val path = args.get("path")?.asString ?: return@withContext "Error: Missing 'path' argument"
                    val file = File(path)
                    if (file.exists() && file.canRead()) {
                        file.readText()
                    } else {
                        // Fallback to root cat
                        val res = Shell.cmd("cat \"$path\" 2>&1").exec()
                        res.out.joinToString("\n")
                    }
                }

                "write_file" -> {
                    val path = args.get("path")?.asString ?: return@withContext "Error: Missing 'path' argument"
                    val content = args.get("content")?.asString ?: ""
                    try {
                        val file = File(path)
                        file.parentFile?.mkdirs()
                        file.writeText(content)
                        "Successfully written ${content.length} characters to $path"
                    } catch (e: Exception) {
                        // Fallback to base64 root write
                        val b64 = android.util.Base64.encodeToString(content.toByteArray(), android.util.Base64.NO_WRAP)
                        val res = Shell.cmd("echo '$b64' | base64 -d > \"$path\"").exec()
                        if (res.isSuccess) "Successfully written via root to $path" else "Failed to write: ${res.err.joinToString("\n")}"
                    }
                }

                "list_dir" -> {
                    val path = args.get("path")?.asString ?: defaultWorkspace
                    val file = File(path)
                    if (file.exists() && file.isDirectory) {
                        val list = file.listFiles()?.map { if (it.isDirectory) "${it.name}/" else it.name } ?: emptyList()
                        list.joinToString("\n")
                    } else {
                        val res = Shell.cmd("ls -la \"$path\" 2>&1").exec()
                        res.out.joinToString("\n")
                    }
                }

                else -> "Unknown tool '$name'"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Tool execution exception: $name", e)
            "Error executing $name: ${e.message}"
        }
    }

    /**
     * Полноценный нативный агентский цикл ReAct с потоковой выдачей событий в UI
     */
    fun streamPrompt(
        prompt: String,
        model: String = "gemini-3.8-flash-medium",
        effort: EffortLevel = EffortLevel.MEDIUM,
        workspace: String = "/data/local/tmp",
        conversationId: String? = null
    ): Flow<StreamOutputEnvelope> = flow {
        val effectiveConvId = conversationId ?: UUID.randomUUID().toString()

        // 1. Emit init event
        emit(
            StreamOutputEnvelope(
                event = "init",
                conversationId = effectiveConvId,
                init = StreamInitData(
                    cwd = workspace,
                    tools = listOf("run_command", "read_file", "write_file", "list_dir"),
                    permissionMode = "dangerously-skip-permissions"
                )
            )
        )

        val conversationContents = conversationHistories.getOrPut(effectiveConvId) {
            java.util.Collections.synchronizedList(mutableListOf())
        }

        // Initial user prompt
        conversationContents.add(JsonObject().apply {
            addProperty("role", "user")
            val parts = JsonArray().apply {
                add(JsonObject().apply { addProperty("text", prompt) })
            }
            add("parts", parts)
        })

        val toolDefs = getToolDefinitions()
        var turnCount = 0
        var totalResponseText = ""
        var stepIndex = 0

        while (turnCount < MAX_TOOL_TURNS) {
            turnCount++
            var currentTurnText = ""
            var currentTurnThinking = ""
            val currentToolCalls = mutableListOf<AgyCloudCodeClient.SseEvent.ToolCall>()
            var isFinished = false
            var finishReason: String? = null
            var promptTokens = 0
            var candidateTokens = 0

            val effectiveModel = when {
                model.startsWith("gemini-3.8-pro") && !model.endsWith("-low") && !model.endsWith("-medium") && !model.endsWith("-high") -> {
                    "gemini-3.8-pro-${effort.flagValue}"
                }
                model.startsWith("gemini-3.8-flash") && !model.endsWith("-low") && !model.endsWith("-medium") && !model.endsWith("-high") -> {
                    "gemini-3.8-flash-${effort.flagValue}"
                }
                model.startsWith("gemini-3.8") && !model.endsWith("-low") && !model.endsWith("-medium") && !model.endsWith("-high") -> {
                    "${model}-${effort.flagValue}"
                }
                else -> model
            }

            // Stream one turn from Google Cloud Code
            client.streamGenerateContent(
                model = effectiveModel,
                contents = conversationContents,
                tools = toolDefs,
                systemInstruction = SYSTEM_PROMPT
            ).collect { event ->
                when (event) {
                    is AgyCloudCodeClient.SseEvent.ThoughtDelta -> {
                        currentTurnThinking += event.thought
                        stepIndex++
                        emit(
                            StreamOutputEnvelope(
                                event = "step_update",
                                stepUpdate = StreamStepUpdate(
                                    conversationId = effectiveConvId,
                                    stepIndex = stepIndex,
                                    state = "ACTIVE",
                                    stepType = "agent_response",
                                    thinkingDelta = event.thought
                                )
                            )
                        )
                    }

                    is AgyCloudCodeClient.SseEvent.TextDelta -> {
                        currentTurnText += event.text
                        totalResponseText += event.text
                        stepIndex++
                        emit(
                            StreamOutputEnvelope(
                                event = "step_update",
                                stepUpdate = StreamStepUpdate(
                                    conversationId = effectiveConvId,
                                    stepIndex = stepIndex,
                                    state = "ACTIVE",
                                    stepType = "agent_response",
                                    textDelta = event.text
                                )
                            )
                        )
                    }

                    is AgyCloudCodeClient.SseEvent.ToolCall -> {
                        currentToolCalls.add(event)
                        stepIndex++
                        val parsedSummary = try {
                            JsonParser.parseString(event.argsJson).asJsonObject.get("toolSummary")?.asString
                                ?: JsonParser.parseString(event.argsJson).asJsonObject.get("tool_summary")?.asString
                        } catch (e: Exception) { null }
                        emit(
                            StreamOutputEnvelope(
                                event = "step_update",
                                stepUpdate = StreamStepUpdate(
                                    conversationId = effectiveConvId,
                                    stepIndex = stepIndex,
                                    state = "ACTIVE",
                                    stepType = "tool_call",
                                    toolName = event.name,
                                    toolArgs = event.argsJson,
                                    toolSummary = parsedSummary
                                )
                            )
                        )
                    }

                    is AgyCloudCodeClient.SseEvent.Finished -> {
                        isFinished = true
                        finishReason = event.finishReason
                        promptTokens = event.promptTokens
                        candidateTokens = event.candidateTokens
                    }

                    is AgyCloudCodeClient.SseEvent.Error -> {
                        emit(
                            StreamOutputEnvelope(
                                event = "result",
                                result = StreamResult(
                                    conversationId = effectiveConvId,
                                    status = "ERROR",
                                    error = event.message,
                                    response = totalResponseText
                                )
                            )
                        )
                        return@collect
                    }
                }
            }

            // Record model's turn in conversation history
            val modelTurn = JsonObject().apply {
                addProperty("role", "model")
                val parts = JsonArray()
                if (currentTurnText.isNotEmpty()) {
                    parts.add(JsonObject().apply { addProperty("text", currentTurnText) })
                }
                currentToolCalls.forEach { tc ->
                    parts.add(JsonObject().apply {
                        if (!tc.thoughtSignature.isNullOrEmpty()) {
                            addProperty("thoughtSignature", tc.thoughtSignature)
                        }
                        val fc = JsonObject().apply {
                            addProperty("name", tc.name)
                            if (tc.id.isNotEmpty()) {
                                addProperty("id", tc.id)
                            }
                            add("args", try {
                                JsonParser.parseString(tc.argsJson).asJsonObject
                            } catch (e: Exception) { JsonObject() })
                        }
                        add("functionCall", fc)
                    })
                }
                add("parts", parts)
            }
            conversationContents.add(modelTurn)

            // If model requested tool calls, execute them and continue agent loop
            if (currentToolCalls.isNotEmpty()) {
                val functionResponseParts = JsonArray()

                for (tc in currentToolCalls) {
                    val output = executeTool(tc.name, tc.argsJson, workspace)
                    stepIndex++

                    val parsedSummary = try {
                        JsonParser.parseString(tc.argsJson).asJsonObject.get("toolSummary")?.asString
                            ?: JsonParser.parseString(tc.argsJson).asJsonObject.get("tool_summary")?.asString
                    } catch (e: Exception) { null }

                    // Emit tool completion event to UI
                    emit(
                        StreamOutputEnvelope(
                            event = "step_update",
                            stepUpdate = StreamStepUpdate(
                                conversationId = effectiveConvId,
                                stepIndex = stepIndex,
                                state = "DONE",
                                stepType = "tool_call",
                                toolName = tc.name,
                                toolArgs = tc.argsJson,
                                toolOutput = output,
                                toolSummary = parsedSummary
                            )
                        )
                    )

                    // Format tool output for next turn
                    val fnResp = JsonObject().apply {
                        val fnObj = JsonObject().apply {
                            addProperty("name", tc.name)
                            if (tc.id.isNotEmpty()) {
                                addProperty("id", tc.id)
                            }
                            val respObj = JsonObject().apply {
                                addProperty("result", output)
                            }
                            add("response", respObj)
                        }
                        add("functionResponse", fnObj)
                    }
                    functionResponseParts.add(fnResp)
                }

                // Add function responses as user turn
                val userFuncTurn = JsonObject().apply {
                    addProperty("role", "user")
                    add("parts", functionResponseParts)
                }
                conversationContents.add(userFuncTurn)

            } else {
                // No tools called, agent finished response
                emit(
                    StreamOutputEnvelope(
                        event = "result",
                        result = StreamResult(
                            conversationId = effectiveConvId,
                            status = "SUCCESS",
                            response = totalResponseText,
                            numTurns = turnCount,
                            usage = StreamUsage(
                                inputTokens = promptTokens,
                                outputTokens = candidateTokens,
                                totalTokens = promptTokens + candidateTokens
                            )
                        )
                    )
                )
                break
            }
        }
    }.flowOn(Dispatchers.IO)
}
