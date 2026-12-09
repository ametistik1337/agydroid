package dev.borich.agydroid.ui.components

import dev.borich.agydroid.settings.GeminiRulesManager
import dev.borich.agydroid.settings.GeminiRulesManager.TargetScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiEditorModalDialogTest {

    @Test
    fun testLineAndCharCountingLogic() {
        // Empty text case
        val emptyText = ""
        val emptyLines = if (emptyText.isEmpty()) 0 else emptyText.count { it == '\n' } + 1
        assertEquals(0, emptyLines)
        assertEquals(0, emptyText.length)

        // Single line case
        val singleLine = "Single line without newline"
        val singleLines = if (singleLine.isEmpty()) 0 else singleLine.count { it == '\n' } + 1
        assertEquals(1, singleLines)
        assertEquals(27, singleLine.length)

        // Multi-line markdown case
        val multiLine = "# Instructions\n\n- Rule 1\n- Rule 2\n"
        val countLines = if (multiLine.isEmpty()) 0 else multiLine.count { it == '\n' } + 1
        assertEquals(5, countLines)
        assertEquals(34, multiLine.length)
    }

    @Test
    fun testLineNumbersGutterGeneration() {
        val lineCount1 = maxOf(1, 0)
        val gutter1 = (1..lineCount1).joinToString("\n")
        assertEquals("1", gutter1)

        val lineCount5 = 5
        val gutter5 = (1..lineCount5).joinToString("\n")
        assertEquals("1\n2\n3\n4\n5", gutter5)
    }

    @Test
    fun testDefaultTemplatesValidity() {
        val globalTemplate = GeminiRulesManager.getDefaultTemplate(TargetScope.GLOBAL)
        val projectTemplate = GeminiRulesManager.getDefaultTemplate(TargetScope.PROJECT, "/agents/my_project")

        assertTrue("Global template must not be empty", globalTemplate.isNotBlank())
        assertTrue("Project template must not be empty", projectTemplate.isNotBlank())
        assertTrue("Global template should contain markdown headers", globalTemplate.contains("#"))
        assertTrue("Project template should contain markdown headers", projectTemplate.contains("#"))
    }

    @Test
    fun testCursorSafeOffsetAndLineCalculation() {
        val text = "Line 0\nLine 1\nLine 2\nLine 3"
        val offsetInside = 15 // inside Line 2
        val safeOffset = offsetInside.coerceIn(0, text.length)
        val lineIndex = text.take(safeOffset).count { it == '\n' }
        assertEquals(2, lineIndex)

        // Cursor out of bounds clamping
        val negativeOffset = -5
        assertEquals(0, negativeOffset.coerceIn(0, text.length))

        val overflowOffset = 1000
        assertEquals(text.length, overflowOffset.coerceIn(0, text.length))
    }

    @Test
    fun testEditorScrollTargetCalculationWithBuffer() {
        val viewportHeight = 500f
        val bufferPx = 100f
        val lineHeightPx = 30f
        val maxValue = 1000

        // Case 1: Cursor comfortably inside viewport [100, 600]
        val currentScroll = 100f
        val visibleTop = currentScroll
        val visibleBottom = currentScroll + viewportHeight // 600f

        val cursorTopInside = 250f
        val cursorBottomInside = cursorTopInside + lineHeightPx // 280f
        val effectiveBuffer = minOf(bufferPx, maxOf(0f, (viewportHeight - lineHeightPx) / 2f))

        val scrollInside: Float? = when {
            cursorTopInside - effectiveBuffer < visibleTop - 2f -> cursorTopInside - effectiveBuffer
            cursorBottomInside + effectiveBuffer > visibleBottom + 2f -> cursorBottomInside + effectiveBuffer - viewportHeight
            else -> null
        }
        assertEquals(null, scrollInside)

        // Case 2: Cursor below visible bottom (user typed new lines or keyboard opened)
        val cursorTopBelow = 550f
        val cursorBottomBelow = cursorTopBelow + lineHeightPx // 580f
        val scrollBelow: Float? = when {
            cursorTopBelow - effectiveBuffer < visibleTop - 2f -> cursorTopBelow - effectiveBuffer
            cursorBottomBelow + effectiveBuffer > visibleBottom + 2f -> cursorBottomBelow + effectiveBuffer - viewportHeight
            else -> null
        }
        // 580 + 100 - 500 = 180f
        assertEquals(180f, scrollBelow)

        // Case 3: Cursor above visible top (user navigated up)
        val cursorTopAbove = 50f
        val cursorBottomAbove = cursorTopAbove + lineHeightPx // 80f
        val scrollAbove: Float? = when {
            cursorTopAbove - effectiveBuffer < visibleTop - 2f -> cursorTopAbove - effectiveBuffer
            cursorBottomAbove + effectiveBuffer > visibleBottom + 2f -> cursorBottomAbove + effectiveBuffer - viewportHeight
            else -> null
        }
        // 50 - 100 = -50f, clamped to 0
        assertEquals(-50f, scrollAbove)
        val clampedScrollAbove = scrollAbove!!.toInt().coerceIn(0, maxValue)
        assertEquals(0, clampedScrollAbove)
    }
}
