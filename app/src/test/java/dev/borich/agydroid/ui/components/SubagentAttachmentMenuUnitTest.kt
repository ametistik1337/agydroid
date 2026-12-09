package dev.borich.agydroid.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubagentAttachmentMenuUnitTest {

    @Test
    fun testAgentTaskInfoTitleFallback() {
        val taskWithName = AgentTaskInfo(
            id = "sub_1",
            name = "DeepCoder",
            role = "Code Specialist",
            status = "running",
            isRunning = true
        )
        assertEquals("DeepCoder", taskWithName.title)

        val taskWithEmptyName = AgentTaskInfo(
            id = "sub_2",
            name = "",
            role = "Investigator",
            status = "running",
            isRunning = true
        )
        assertEquals("Investigator", taskWithEmptyName.title)

        val taskBothBlank = AgentTaskInfo(
            id = "sub_3",
            name = "   ",
            role = "",
            status = "running",
            isRunning = true
        )
        assertEquals("", taskBothBlank.title)
    }

    @Test
    fun testSubagentMenuFilterExcludesNativeLoopAndIdleTasks() {
        val tasks = listOf(
            AgentTaskInfo(
                id = "native_loop",
                name = "Основной агент",
                role = "Main Agent Loop",
                type = "main_agent",
                status = "running",
                isRunning = true
            ),
            AgentTaskInfo(
                id = "sub_1",
                name = "DeepCoder",
                role = "Coder",
                type = "subagent",
                status = "running",
                isRunning = true
            ),
            AgentTaskInfo(
                id = "sub_2",
                name = "DeepInvestigator",
                role = "Investigator",
                type = "subagent",
                status = "completed",
                isRunning = false
            ),
            AgentTaskInfo(
                id = "sub_3",
                name = "ResearchAgent",
                role = "Researcher",
                type = "subagent",
                status = "running",
                isRunning = true
            ),
            AgentTaskInfo(
                id = "engine_1",
                name = "NativeAgentEngine",
                role = "Engine",
                type = "subagent",
                status = "running",
                isRunning = true
            )
        )

        // Matching PromptInputBar filter predicate:
        val runningSubagents = tasks.filter {
            it.isRunning && it.id != "native_loop" && it.type != "main_agent" && it.name != "Основной агент" && it.name != "NativeAgentEngine"
        }

        assertEquals(2, runningSubagents.size)
        assertEquals("sub_1", runningSubagents[0].id)
        assertEquals("sub_3", runningSubagents[1].id)
    }

    @Test
    fun testDisplayNameResolutionFallback() {
        val taskWithBothBlank = AgentTaskInfo(
            id = "task_uuid_12345",
            name = "   ",
            role = "   ",
            status = "running",
            isRunning = true
        )
        val displayName = taskWithBothBlank.title.trim().ifBlank { taskWithBothBlank.role.trim() }.ifBlank { taskWithBothBlank.name.trim() }.ifBlank { taskWithBothBlank.id.take(12) }.ifBlank { "subagent" }
        assertEquals("task_uuid_12", displayName)
    }

    @Test
    fun testSubagentCancellationCallback() {
        var cancelledTaskId: String? = null
        val onCancel: (String) -> Unit = { id -> cancelledTaskId = id }

        val subagent = AgentTaskInfo(
            id = "task_999",
            name = "Worker",
            role = "Task Worker",
            type = "subagent",
            status = "running",
            isRunning = true
        )

        onCancel(subagent.id)
        assertEquals("task_999", cancelledTaskId)
    }

    @Test
    fun testEmptySubagentsList() {
        val tasks = emptyList<AgentTaskInfo>()
        val filtered = tasks.filter {
            it.isRunning && it.id != "native_loop" && it.type != "main_agent" && it.name != "Основной агент"
        }
        assertTrue(filtered.isEmpty())
    }

    @Test
    fun testMultipleSubagentsOrderingPreserved() {
        val tasks = (1..10).map { i ->
            AgentTaskInfo(
                id = "sub_$i",
                name = "Worker-$i",
                role = "Role $i",
                type = "subagent",
                status = "running",
                isRunning = true
            )
        }

        val filtered = tasks.filter {
            it.isRunning && it.id != "native_loop" && it.type != "main_agent" && it.name != "Основной агент"
        }

        assertEquals(10, filtered.size)
        assertEquals("sub_1", filtered.first().id)
        assertEquals("sub_10", filtered.last().id)
    }

    @Test
    fun testDisplayNameOmitsSubagentPrefix() {
        val task = AgentTaskInfo(
            id = "task_42",
            name = "DeepCoder",
            role = "Coding Specialist",
            status = "running",
            isRunning = true
        )
        val displayName = task.title.trim().ifBlank { task.role.trim() }.ifBlank { task.name.trim() }.ifBlank { task.id.take(12) }.ifBlank { "subagent" }
        assertEquals("DeepCoder", displayName)
        assertFalse(displayName.startsWith("[SUBAGENT]"))
    }

    @Test
    fun testDropletSelectionAndToggleLogic() {
        var selectedDropletTaskId: String? = null

        val task1 = AgentTaskInfo(id = "sub_1", name = "Agent1", role = "Role1", status = "running", isRunning = true)
        val task2 = AgentTaskInfo(id = "sub_2", name = "Agent2", role = "Role2", status = "running", isRunning = true)

        // Select task1
        selectedDropletTaskId = if (selectedDropletTaskId == task1.id) null else task1.id
        assertEquals("sub_1", selectedDropletTaskId)

        // Select task2 switches selection
        selectedDropletTaskId = if (selectedDropletTaskId == task2.id) null else task2.id
        assertEquals("sub_2", selectedDropletTaskId)

        // Clicking task2 again toggles off (dismisses droplet)
        selectedDropletTaskId = if (selectedDropletTaskId == task2.id) null else task2.id
        assertEquals(null, selectedDropletTaskId)
    }

    @Test
    fun testDropletPromptFormatting() {
        val longPrompt = "a".repeat(150)
        val formatted = if (longPrompt.length > 120) {
            "${longPrompt.take(120)}..."
        } else {
            longPrompt
        }
        assertEquals(123, formatted.length)
        assertTrue(formatted.endsWith("..."))
        assertEquals("a".repeat(120) + "...", formatted)
    }

    @Test
    fun testDropletTaskOutputField() {
        val taskWithOutput = AgentTaskInfo(
            id = "sub_out",
            name = "Worker",
            role = "Worker Role",
            status = "completed",
            isRunning = false,
            logs = listOf("Tool call finished", "Done"),
            output = "Successfully compiled classes."
        )
        assertEquals("Successfully compiled classes.", taskWithOutput.output)
    }
}
