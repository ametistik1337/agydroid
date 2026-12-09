package dev.borich.agydroid.ui.components

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.runtime.SideEffect
import android.view.WindowManager
import dev.borich.agydroid.settings.GeminiRulesManager
import dev.borich.agydroid.settings.GeminiRulesManager.TargetScope
import dev.borich.agydroid.ui.theme.LocalAppColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Kinetix DS / Material 3 Expressive compliant modal dialog for viewing,
 * editing, validating, and saving GEMINI.md instructions (both global and project-level).
 *
 * Adheres strictly to the terminal minimalism standard:
 * - Flat dark surfaces
 * - 1px crisp subpixel borders
 * - Monospace JetBrains Mono rhythm for markdown editor and telemetry
 * - Analytical ODE spring animations for scope tab selector
 * - Complete absence of emoji
 * - Tactile press feedback
 */
@Composable
fun GeminiEditorModalDialog(
    currentWorkspace: String,
    initialScope: TargetScope = TargetScope.PROJECT,
    onDismiss: () -> Unit,
    onSaved: ((File) -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val density = LocalDensity.current

    var selectedScope by remember { mutableStateOf(initialScope) }

    var globalTextFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var projectTextFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var globalLoaded by remember { mutableStateOf(false) }
    var projectLoaded by remember { mutableStateOf(false) }

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isStatusError by remember { mutableStateOf(false) }
    var fileRefreshCounter by remember { mutableStateOf(0) }

    // Load initial content from disk or on manual refresh / workspace change
    LaunchedEffect(selectedScope, currentWorkspace, fileRefreshCounter) {
        when (selectedScope) {
            TargetScope.GLOBAL -> {
                if (!globalLoaded || fileRefreshCounter > 0) {
                    val exists = GeminiRulesManager.fileExists(TargetScope.GLOBAL)
                    val content = if (exists) {
                        GeminiRulesManager.loadContent(TargetScope.GLOBAL)
                    } else {
                        GeminiRulesManager.getDefaultTemplate(TargetScope.GLOBAL)
                    }
                    val currentSel = globalTextFieldValue.selection
                    globalTextFieldValue = TextFieldValue(
                        text = content,
                        selection = TextRange(
                            currentSel.start.coerceIn(0, content.length),
                            currentSel.end.coerceIn(0, content.length)
                        )
                    )
                    globalLoaded = true
                }
            }
            TargetScope.PROJECT -> {
                if (!projectLoaded || fileRefreshCounter > 0) {
                    val exists = GeminiRulesManager.fileExists(TargetScope.PROJECT, currentWorkspace)
                    val content = if (exists) {
                        GeminiRulesManager.loadContent(TargetScope.PROJECT, currentWorkspace)
                    } else {
                        GeminiRulesManager.getDefaultTemplate(TargetScope.PROJECT, currentWorkspace)
                    }
                    val currentSel = projectTextFieldValue.selection
                    projectTextFieldValue = TextFieldValue(
                        text = content,
                        selection = TextRange(
                            currentSel.start.coerceIn(0, content.length),
                            currentSel.end.coerceIn(0, content.length)
                        )
                    )
                    projectLoaded = true
                }
            }
        }
    }

    val currentTextFieldValue = when (selectedScope) {
        TargetScope.GLOBAL -> globalTextFieldValue
        TargetScope.PROJECT -> projectTextFieldValue
    }
    val currentText = currentTextFieldValue.text

    val fileInfo = remember(selectedScope, currentWorkspace, fileRefreshCounter) {
        GeminiRulesManager.getFileInfo(selectedScope, currentWorkspace)
    }

    val linesCount = remember(currentText) {
        if (currentText.isEmpty()) 0 else currentText.count { it == '\n' } + 1
    }
    val charsCount = currentText.length

    val editorScrollState = rememberScrollState()
    val focusRequester = remember { FocusRequester() }
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var editorViewportHeightPx by remember { mutableStateOf(0) }
    val imeBottom = WindowInsets.ime.getBottom(density)

    LaunchedEffect(selectedScope) {
        textLayoutResult = null
        editorScrollState.scrollTo(0)
    }

    // Auto-scroll to cursor when text, cursor position, layout or IME insets change
    LaunchedEffect(
        currentTextFieldValue.selection,
        currentTextFieldValue.text,
        textLayoutResult,
        imeBottom,
        editorViewportHeightPx
    ) {
        val viewportHeight = if (editorScrollState.viewportSize > 0) {
            editorScrollState.viewportSize
        } else {
            editorViewportHeightPx
        }
        if (viewportHeight <= 0) return@LaunchedEffect

        val cursorOffset = currentTextFieldValue.selection.start
        val textLength = currentTextFieldValue.text.length
        val safeOffset = cursorOffset.coerceIn(0, textLength)

        val cursorRect = try {
            val layout = textLayoutResult
            if (layout != null && layout.layoutInput.text.text == currentTextFieldValue.text) {
                layout.getCursorRect(safeOffset)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }

        val lineHeightPx = with(density) { 17.sp.toPx() }
        val cursorTop: Float
        val cursorBottom: Float

        if (cursorRect != null) {
            cursorTop = cursorRect.top
            cursorBottom = cursorRect.bottom
        } else {
            val lineIndex = currentTextFieldValue.text.take(safeOffset).count { it == '\n' }
            cursorTop = lineIndex * lineHeightPx
            cursorBottom = cursorTop + lineHeightPx
        }

        val bufferPx = with(density) { 40.dp.toPx() }
        val cursorHeight = (cursorBottom - cursorTop).coerceAtLeast(lineHeightPx)
        val effectiveBuffer = minOf(bufferPx, maxOf(0f, (viewportHeight - cursorHeight) / 2f))

        val currentScroll = editorScrollState.value.toFloat()
        val visibleTop = currentScroll
        val visibleBottom = currentScroll + viewportHeight

        val targetScroll: Float? = when {
            cursorTop - effectiveBuffer < visibleTop - 2f -> {
                cursorTop - effectiveBuffer
            }
            cursorBottom + effectiveBuffer > visibleBottom + 2f -> {
                cursorBottom + effectiveBuffer - viewportHeight
            }
            else -> null
        }

        targetScroll?.let { target ->
            val clamped = target.toInt().coerceIn(0, editorScrollState.maxValue)
            if (clamped != editorScrollState.value) {
                editorScrollState.animateScrollTo(clamped)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window
                ?: (view as? DialogWindowProvider)?.window
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .statusBarsPadding()
                .imePadding()
                .windowInsetsPadding(
                    WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // 1. Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.accent.copy(alpha = 0.15f))
                                .border(1.dp, colors.accent.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "[CONFIG: GEMINI.md]",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.accent,
                                letterSpacing = 0.8.sp
                            )
                        }

                        Text(
                            text = "Инструкции агента",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.92f) { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Закрыть",
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // 2. Sliding spring pill scope selector (Kinetix DS standard)
                val targetIndex = if (selectedScope == TargetScope.GLOBAL) 0f else 1f
                val animatedIndex by animateFloatAsState(
                    targetValue = targetIndex,
                    animationSpec = spring(
                        dampingRatio = 0.75f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "geminiScopeOffset"
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                        .padding(3.dp)
                ) {
                    val spacing = 4.dp
                    val segmentCount = 2
                    val segmentWidth = if (maxWidth > spacing) {
                        (maxWidth - spacing) / segmentCount
                    } else 0.dp
                    val animatedOffset = (segmentWidth.value * animatedIndex).dp + (spacing.value * animatedIndex).dp

                    // Sliding spring pill background
                    Box(
                        modifier = Modifier
                            .offset(x = animatedOffset)
                            .width(segmentWidth)
                            .height(34.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.accent)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing)
                    ) {
                        // Tab 0: Global
                        val isGlobal = selectedScope == TargetScope.GLOBAL
                        val globalTextColor by animateColorAsState(
                            targetValue = if (isGlobal) colors.onAccent else colors.textPrimary,
                            label = "globalTextColor"
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.96f) {
                                    selectedScope = TargetScope.GLOBAL
                                    statusMessage = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Глобальный (~/.gemini)",
                                color = globalTextColor,
                                fontSize = 11.5.sp,
                                fontWeight = if (isGlobal) FontWeight.Bold else FontWeight.Medium,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        // Tab 1: Project Workspace
                        val isProject = selectedScope == TargetScope.PROJECT
                        val projectTextColor by animateColorAsState(
                            targetValue = if (isProject) colors.onAccent else colors.textPrimary,
                            label = "projectTextColor"
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.96f) {
                                    selectedScope = TargetScope.PROJECT
                                    statusMessage = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Проектный (Workspace)",
                                color = projectTextColor,
                                fontSize = 11.5.sp,
                                fontWeight = if (isProject) FontWeight.Bold else FontWeight.Medium,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                // 3. File Path & Metadata Indicator Box
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant.copy(alpha = 0.6f))
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = fileInfo.displayPath,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1
                            )
                        }

                        // Existence & Size badge
                        val amberColor = Color(0xFFF59E0B)
                        val statusBadgeBg = if (fileInfo.exists) colors.accent.copy(alpha = 0.16f) else amberColor.copy(alpha = 0.16f)
                        val statusBadgeBorder = if (fileInfo.exists) colors.accent.copy(alpha = 0.5f) else amberColor.copy(alpha = 0.5f)
                        val statusBadgeText = if (fileInfo.exists) colors.accent else amberColor

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(statusBadgeBg)
                                .border(1.dp, statusBadgeBorder, RoundedCornerShape(3.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (fileInfo.exists) {
                                    "существует • ${fileInfo.formattedSize}"
                                } else {
                                    "новый файл (будет создан)"
                                },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = statusBadgeText
                            )
                        }
                    }

                    if (selectedScope == TargetScope.PROJECT) {
                        Text(
                            text = "рабочая область: $currentWorkspace",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = colors.textMuted
                        )
                    }
                }

                // 4. Editor Toolbar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Template Button
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.94f) {
                                    val template = GeminiRulesManager.getDefaultTemplate(selectedScope, currentWorkspace)
                                    val newValue = TextFieldValue(
                                        text = template,
                                        selection = TextRange(template.length)
                                    )
                                    if (selectedScope == TargetScope.GLOBAL) {
                                        globalTextFieldValue = newValue
                                    } else {
                                        projectTextFieldValue = newValue
                                    }
                                    statusMessage = "Вставлен шаблон по умолчанию"
                                    isStatusError = false
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoFixHigh,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Шаблон",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                            }
                        }

                        // Reload Button
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.94f) {
                                    val content = GeminiRulesManager.loadContent(selectedScope, currentWorkspace)
                                    val currentSel = currentTextFieldValue.selection
                                    val newValue = TextFieldValue(
                                        text = content,
                                        selection = TextRange(
                                            currentSel.start.coerceIn(0, content.length),
                                            currentSel.end.coerceIn(0, content.length)
                                        )
                                    )
                                    if (selectedScope == TargetScope.GLOBAL) {
                                        globalTextFieldValue = newValue
                                    } else {
                                        projectTextFieldValue = newValue
                                    }
                                    fileRefreshCounter++
                                    statusMessage = "Перечитано с диска"
                                    isStatusError = false
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Перечитать",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = colors.textMuted
                                )
                            }
                        }

                        // Clear Button
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.94f) {
                                    val newValue = TextFieldValue(
                                        text = "",
                                        selection = TextRange.Zero
                                    )
                                    if (selectedScope == TargetScope.GLOBAL) {
                                        globalTextFieldValue = newValue
                                    } else {
                                        projectTextFieldValue = newValue
                                    }
                                    statusMessage = "Поле очищено"
                                    isStatusError = false
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Очистить",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = colors.textMuted
                                )
                            }
                        }
                    }

                    // Telemetry: Lines and Characters
                    Text(
                        text = "L: $linesCount | C: $charsCount",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                }

                // 5. Code / Markdown Multi-line Editor Area with line-number gutter & smooth scrolling
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.bg)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            focusRequester.requestFocus()
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .onGloballyPositioned { coordinates ->
                            editorViewportHeightPx = coordinates.size.height
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(editorScrollState)
                            .padding(bottom = 40.dp)
                    ) {
                        // Line numbers gutter
                        val lineCount = maxOf(1, if (currentText.isEmpty()) 1 else currentText.count { it == '\n' } + 1)
                        val lineNumbersString = remember(lineCount) {
                            (1..lineCount).joinToString("\n")
                        }
                        Text(
                            text = lineNumbersString,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = colors.textMuted.copy(alpha = 0.4f),
                            textAlign = TextAlign.End,
                            modifier = Modifier
                                .widthIn(min = 30.dp)
                                .padding(end = 8.dp)
                        )

                        // Editable text area
                        Box(modifier = Modifier.weight(1f)) {
                            if (currentText.isEmpty()) {
                                Text(
                                    text = "// Введите системные инструкции GEMINI.md...\n// Правила кодинга, соглашения об архитектуре, TDD и ограничения.",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    lineHeight = 17.sp,
                                    color = colors.textMuted.copy(alpha = 0.65f)
                                )
                            }

                            BasicTextField(
                                value = currentTextFieldValue,
                                onValueChange = { updated ->
                                    if (selectedScope == TargetScope.GLOBAL) {
                                        globalTextFieldValue = updated
                                    } else {
                                        projectTextFieldValue = updated
                                    }
                                },
                                onTextLayout = { layoutResult ->
                                    textLayoutResult = layoutResult
                                },
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    lineHeight = 17.sp,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                            )
                        }
                    }
                }

                // 6. Status Message Feedback Banner (if active)
                statusMessage?.let { msg ->
                    val bannerBg = if (isStatusError) Color(0xFFDC4646).copy(alpha = 0.15f) else colors.accent.copy(alpha = 0.15f)
                    val bannerBorder = if (isStatusError) Color(0xFFDC4646).copy(alpha = 0.5f) else colors.accent.copy(alpha = 0.45f)
                    val bannerTextColor = if (isStatusError) Color(0xFFDC4646) else colors.accent

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(bannerBg)
                            .border(1.dp, bannerBorder, RoundedCornerShape(4.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = msg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = bannerTextColor
                        )
                    }
                }

                // 7. Bottom Action Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Close button
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.94f) { onDismiss() }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Отмена",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = colors.textMuted
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    // Save Button
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.accent)
                            .tactileClickable(pressedScale = 0.94f) {
                                val saveResult = GeminiRulesManager.saveContent(
                                    scope = selectedScope,
                                    content = currentText,
                                    workspacePath = currentWorkspace
                                )

                                if (saveResult.isSuccess) {
                                    val savedFile = saveResult.getOrThrow()
                                    fileRefreshCounter++
                                    val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                                    statusMessage = "Файл сохранен: $timeStr (${savedFile.name})"
                                    isStatusError = false

                                    Toast.makeText(
                                        context,
                                        "GEMINI.md сохранен: ${savedFile.absolutePath}",
                                        Toast.LENGTH_SHORT
                                    ).show()

                                    onSaved?.invoke(savedFile)
                                } else {
                                    val err = saveResult.exceptionOrNull()?.message ?: "Неизвестная ошибка записи"
                                    statusMessage = "Ошибка сохранения: $err"
                                    isStatusError = true

                                    Toast.makeText(
                                        context,
                                        "Ошибка сохранения GEMINI.md: $err",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = null,
                                tint = colors.onAccent,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Сохранить",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onAccent
                            )
                        }
                    }
                }
            }
        }
    }
}
