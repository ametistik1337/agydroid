package dev.borich.agydroid

import dev.borich.agydroid.model.BufferFileType
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import dev.borich.agydroid.settings.VerbosityLevel
import dev.borich.agydroid.ui.components.MessageSegment
import dev.borich.agydroid.ui.components.ToolFormatter
import dev.borich.agydroid.ui.components.getFileTypeColor
import dev.borich.agydroid.ui.components.partitionMessageSegments
import dev.borich.agydroid.ui.theme.DriftAccent
import dev.borich.agydroid.ui.theme.DriftMuted
import dev.borich.agydroid.viewmodel.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

class VerbosityAndQueueUnitTest {

    @Test
    fun testVerbosityLevelEnumParsing() {
        assertEquals(VerbosityLevel.LOW, VerbosityLevel.fromId("low"))
        assertEquals(VerbosityLevel.MEDIUM, VerbosityLevel.fromId("medium"))
        assertEquals(VerbosityLevel.HIGH, VerbosityLevel.fromId("high"))
        assertEquals(VerbosityLevel.MEDIUM, VerbosityLevel.fromId("unknown"))
        assertEquals(VerbosityLevel.LOW, VerbosityLevel.fromId("LOW"))
    }

    @Test
    fun testSynthesizeTurnSummaryEdgeCases() {
        // Empty
        assertEquals("", ToolFormatter.synthesizeTurnSummary(emptyList()))

        // Single tool
        val single = listOf(
            ToolCallInfo(id = "1", name = "read_file", arguments = "{}")
        )
        assertEquals("Чтение файла", ToolFormatter.synthesizeTurnSummary(single))

        // Multiple reads - reflects last action without appended count in title
        val multipleReads = listOf(
            ToolCallInfo(id = "1", name = "read_file", arguments = "{}"),
            ToolCallInfo(id = "2", name = "view_file", arguments = "{}"),
            ToolCallInfo(id = "3", name = "cat", arguments = "{}")
        )
        assertEquals("Чтение файла", ToolFormatter.synthesizeTurnSummary(multipleReads))

        // Multiple commands - reflects last action (gradlew build -> Сборка проекта)
        val multipleCommands = listOf(
            ToolCallInfo(id = "1", name = "run_command", arguments = "{\"command\": \"git status\"}"),
            ToolCallInfo(id = "2", name = "bash", arguments = "{\"command\": \"./gradlew build\"}")
        )
        assertEquals("Сборка проекта", ToolFormatter.synthesizeTurnSummary(multipleCommands))

        // Multiple writes - reflects last action
        val multipleWrites = listOf(
            ToolCallInfo(id = "1", name = "write_file", arguments = "{}"),
            ToolCallInfo(id = "2", name = "edit_file", arguments = "{}")
        )
        assertEquals("Запись файла", ToolFormatter.synthesizeTurnSummary(multipleWrites))

        // Mixed reads and searches - reflects last action
        val searchAndRead = listOf(
            ToolCallInfo(id = "1", name = "grep_search", arguments = "{}"),
            ToolCallInfo(id = "2", name = "read_file", arguments = "{}")
        )
        assertEquals("Чтение файла", ToolFormatter.synthesizeTurnSummary(searchAndRead))

        // Mixed write and read - reflects last action (replace_file_content -> Запись файла)
        val writeAndRead = listOf(
            ToolCallInfo(id = "1", name = "read_file", arguments = "{}"),
            ToolCallInfo(id = "2", name = "replace_file_content", arguments = "{}")
        )
        assertEquals("Запись файла", ToolFormatter.synthesizeTurnSummary(writeAndRead))
    }

    @Test
    fun testGetFileTypeColorNoRainbowColors() {
        // Verify all BufferFileType return either DriftAccent or DriftMuted, no rainbow hexes
        for (type in BufferFileType.values()) {
            val color = getFileTypeColor(type)
            assertTrue(
                "Color for $type must be DriftAccent or DriftMuted, but was $color",
                color == DriftAccent || color == DriftMuted
            )
        }
    }

    @Test
    fun testQueuedMessageQueueOrder() {
        val queue = ConcurrentLinkedQueue<ChatViewModel.QueuedMessage>()
        val msg1 = ChatViewModel.QueuedMessage("Первый запрос", emptyList(), true)
        val msg2 = ChatViewModel.QueuedMessage("Второй запрос", emptyList(), true)

        queue.add(msg1)
        queue.add(msg2)

        assertEquals("Первый запрос", queue.poll()?.prompt)
        assertEquals("Второй запрос", queue.poll()?.prompt)
        assertTrue(queue.isEmpty())
    }

    @Test
    fun testEffectiveToolSummaryExtraction() {
        // Direct property
        val direct = ToolCallInfo(
            name = "run_command",
            arguments = "{}",
            toolSummary = "Direct summary"
        )
        assertEquals("Direct summary", direct.effectiveToolSummary)

        // toolAction from arguments
        val withToolAction = ToolCallInfo(
            name = "run_command",
            arguments = "{\"toolAction\": \"Checking git status\", \"CommandLine\": \"git status\"}"
        )
        assertEquals("Checking git status", withToolAction.effectiveToolSummary)

        // toolSummary from arguments
        val withToolSummary = ToolCallInfo(
            name = "run_command",
            arguments = "{\"toolSummary\": \"Git status check\", \"CommandLine\": \"git status\"}"
        )
        assertEquals("Git status check", withToolSummary.effectiveToolSummary)

        // snake_case tool_action
        val withSnakeAction = ToolCallInfo(
            name = "run_command",
            arguments = "{\"tool_action\": \"Running tests\", \"CommandLine\": \"./gradlew test\"}"
        )
        assertEquals("Running tests", withSnakeAction.effectiveToolSummary)

        // snake_case tool_summary
        val withSnakeSummary = ToolCallInfo(
            name = "run_command",
            arguments = "{\"tool_summary\": \"Test execution\", \"CommandLine\": \"./gradlew test\"}"
        )
        assertEquals("Test execution", withSnakeSummary.effectiveToolSummary)

        // Fallbacks: summary and action
        val withSummary = ToolCallInfo(
            name = "cat",
            arguments = "{\"summary\": \"View logs\"}"
        )
        assertEquals("View logs", withSummary.effectiveToolSummary)

        val withAction = ToolCallInfo(
            name = "bash",
            arguments = "{\"action\": \"List files\"}"
        )
        assertEquals("List files", withAction.effectiveToolSummary)

        // Invalid JSON returns null
        val invalidJson = ToolCallInfo(
            name = "run_command",
            arguments = "not a valid json"
        )
        assertEquals(null, invalidJson.effectiveToolSummary)
    }

    @Test
    fun testSynthesizeTurnSummaryWithOriginalToolActionAndSummary() {
        // Single tool with toolAction in -ing form
        val gitStatusTool = ToolCallInfo(
            id = "1",
            name = "run_command",
            arguments = "{\"toolAction\": \"Checking git status\", \"CommandLine\": \"git status\"}"
        )
        assertEquals("Проверка статуса Git", ToolFormatter.synthesizeTurnSummary(listOf(gitStatusTool)))

        // Single tool with toolSummary noun phrase
        val testsTool = ToolCallInfo(
            id = "2",
            name = "run_command",
            arguments = "{\"toolSummary\": \"Test execution\", \"CommandLine\": \"./gradlew test\"}"
        )
        assertEquals("Запуск тестов", ToolFormatter.synthesizeTurnSummary(listOf(testsTool)))

        // Multiple commands with specific toolAction - reflects LAST action!
        val multiWithAction = listOf(
            gitStatusTool,
            testsTool
        )
        assertEquals("Запуск тестов", ToolFormatter.synthesizeTurnSummary(multiWithAction))

        // Directory analysis action
        val dirTool = ToolCallInfo(
            id = "4",
            name = "list_dir",
            arguments = "{\"toolAction\": \"Analyzing directory\", \"DirectoryPath\": \"/app\"}"
        )
        assertEquals("Анализ каталога", ToolFormatter.synthesizeTurnSummary(listOf(dirTool)))
    }

    @Test
    fun testQueuedMessagesSettingNormalization() {
        fun normalize(value: String): String =
            if (value.contains("queue", ignoreCase = true)) "queue" else "send-immediately"

        assertEquals("queue", normalize("queue"))
        assertEquals("queue", normalize("queue-during-turn"))
        assertEquals("queue", normalize("QUEUE"))
        assertEquals("queue", normalize("queue_messages"))
        assertEquals("send-immediately", normalize("send-immediately"))
        assertEquals("send-immediately", normalize("send_immediately"))
        assertEquals("send-immediately", normalize("interrupt"))

        // shouldQueue check as implemented in ChatViewModel
        fun shouldQueue(queuedSetting: String): Boolean {
            val s = queuedSetting.lowercase()
            return s == "queue" || s.contains("queue") || s.contains("invocation")
        }

        assertTrue(shouldQueue("queue"))
        assertTrue(shouldQueue("queue-during-turn"))
        assertTrue(shouldQueue("QUEUE"))
        assertTrue(!shouldQueue("send-immediately"))
        assertTrue(!shouldQueue("interrupt"))
    }

    @Test
    fun testExtractSessionInputHistoryStrictlyPerChat() {
        val messages = listOf(
            ChatMessage(id = "1", role = MessageRole.USER, content = "Первый запрос"),
            ChatMessage(id = "2", role = MessageRole.ASSISTANT, content = "Ответ 1"),
            ChatMessage(id = "3", role = MessageRole.USER, content = "Второй запрос"),
            ChatMessage(id = "4", role = MessageRole.SYSTEM, content = "Лог системы"),
            ChatMessage(id = "5", role = MessageRole.USER, content = "Третий запрос"),
            ChatMessage(id = "6", role = MessageRole.USER, content = "Второй запрос") // повтор
        )

        val history = ChatViewModel.extractSessionInputHistory(messages)

        // Должно вернуть сообщения пользователя в обратном порядке (последние первыми) без дубликатов
        assertEquals(3, history.size)
        assertEquals("Второй запрос", history[0]) // самый свежий
        assertEquals("Третий запрос", history[1])
        assertEquals("Первый запрос", history[2])

        // Пустая сессия дает пустую историю
        val emptyHistory = ChatViewModel.extractSessionInputHistory(emptyList())
        assertTrue(emptyHistory.isEmpty())
    }

    @Test
    fun testAccountRemovalFallbackLogic() {
        val accounts = listOf("test1@gmail.com", "test2@gmail.com", "test3@gmail.com")
        val removedEmail = "test1@gmail.com"
        val remaining = accounts.filter { !it.equals(removedEmail, ignoreCase = true) }

        assertEquals(2, remaining.size)
        assertEquals("test2@gmail.com", remaining.first())
        assertTrue(!remaining.contains(removedEmail))

        // When removing the only account
        val singleAccount = listOf("only@gmail.com")
        val remainingSingle = singleAccount.filter { !it.equals("only@gmail.com", ignoreCase = true) }
        assertTrue(remainingSingle.isEmpty())
    }

    @Test
    fun testPartitionMessageSegmentsChronologicalInterleaving() {
        // talk 1 (len 10) -> cmd 1, cmd 2 (offset 10) -> talk 2 (len 10) -> cmd 3 (offset 20) -> talk 3
        val content = "talk111111" + "talk222222" + "talk333333"
        val tools = listOf(
            ToolCallInfo(id = "1", name = "read_file", arguments = "{}", contentOffset = 10),
            ToolCallInfo(id = "2", name = "read_file", arguments = "{}", contentOffset = 10),
            ToolCallInfo(id = "3", name = "run_command", arguments = "{}", contentOffset = 20)
        )

        val segments = partitionMessageSegments(content, tools, isStreaming = false)

        assertEquals(5, segments.size)
        assertTrue(segments[0] is MessageSegment.Text)
        assertEquals("talk111111", (segments[0] as MessageSegment.Text).content)

        assertTrue(segments[1] is MessageSegment.ToolCluster)
        assertEquals(listOf("1", "2"), (segments[1] as MessageSegment.ToolCluster).tools.map { it.id })

        assertTrue(segments[2] is MessageSegment.Text)
        assertEquals("talk222222", (segments[2] as MessageSegment.Text).content)

        assertTrue(segments[3] is MessageSegment.ToolCluster)
        assertEquals(listOf("3"), (segments[3] as MessageSegment.ToolCluster).tools.map { it.id })

        assertTrue(segments[4] is MessageSegment.Text)
        assertEquals("talk333333", (segments[4] as MessageSegment.Text).content)
    }

    @Test
    fun testPartitionMessageSegmentsSingleBatchStackedAtBottom() {
        // When all commands are in a single batch before talk (offset <= 0),
        // they must be stacked at the bottom of the response, NOT at the top.
        val content = "Here is the comprehensive response after running tools."
        val tools = listOf(
            ToolCallInfo(id = "1", name = "read_file", arguments = "{}", contentOffset = 0),
            ToolCallInfo(id = "2", name = "run_command", arguments = "{}", contentOffset = 0),
            ToolCallInfo(id = "3", name = "write_file", arguments = "{}", contentOffset = 0)
        )

        val segments = partitionMessageSegments(content, tools, isStreaming = false)

        assertEquals(2, segments.size)
        assertTrue(segments[0] is MessageSegment.Text)
        assertEquals(content, (segments[0] as MessageSegment.Text).content)

        assertTrue(segments[1] is MessageSegment.ToolCluster)
        assertEquals(3, (segments[1] as MessageSegment.ToolCluster).tools.size)
    }

    @Test
    fun testPartitionMessageSegmentsLegacySessionsWithoutOffsets() {
        // Legacy sessions where contentOffset = -1: all tools stacked at bottom
        val content = "Legacy answer"
        val tools = listOf(
            ToolCallInfo(id = "1", name = "read_file", arguments = "{}", contentOffset = -1),
            ToolCallInfo(id = "2", name = "read_file", arguments = "{}", contentOffset = -1)
        )

        val segments = partitionMessageSegments(content, tools, isStreaming = false)

        assertEquals(2, segments.size)
        assertTrue(segments[0] is MessageSegment.Text)
        assertEquals("Legacy answer", (segments[0] as MessageSegment.Text).content)
        assertTrue(segments[1] is MessageSegment.ToolCluster)
    }

    @Test
    fun testPartitionMessageSegmentsToolsOnlyNoText() {
        val tools = listOf(
            ToolCallInfo(id = "1", name = "read_file", arguments = "{}"),
            ToolCallInfo(id = "2", name = "run_command", arguments = "{}")
        )

        val segments = partitionMessageSegments("", tools, isStreaming = true)

        assertEquals(2, segments.size)
        assertTrue(segments[0] is MessageSegment.ToolCluster)
        assertTrue(segments[1] is MessageSegment.Text)
        assertTrue((segments[1] as MessageSegment.Text).isStreaming)
    }
}
