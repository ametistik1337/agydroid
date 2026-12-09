package dev.borich.agydroid.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.borich.agydroid.R
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.SlashCommand
import dev.borich.agydroid.model.SlashCommands
import dev.borich.agydroid.model.modelSupportsEffort

import dev.borich.agydroid.ui.theme.LocalAppColors
import dev.borich.agydroid.voice.VoiceState
import dev.borich.agydroid.voice.rememberVoiceToTextManager

fun formatShortModelName(modelId: String): String {
    val clean = dev.borich.agydroid.model.stripEffortSuffix(modelId.lowercase())
    return when {
        clean.contains("hydrogen") -> "gemini-4-hydrogen"
        clean.contains("neon") && clean.contains("orchestrator") -> "orchestrator-neon"
        clean.contains("neon") -> "gemini-4-neon"
        clean.contains("carbon") -> "gemini-4-carbon"
        clean.contains("orchestrator") -> clean.removePrefix("gemini-pro-")
        clean.contains("3.8") && clean.contains("pro") -> "gemini-3.8-pro"
        clean.contains("3.8") && clean.contains("flash") -> "gemini-3.8"
        clean.startsWith("gemini-3.8") -> "gemini-3.8"
        clean.contains("sonnet") && (clean.contains("5.5") || clean.contains("5-5")) -> "claude-sonnet-5.5"
        clean.contains("opus") && (clean.contains("5.5") || clean.contains("5-5")) -> "claude-opus-5.5"
        (clean.contains("sonnet") && (clean.contains("4") || clean.contains("4.6") || clean.contains("4-6"))) -> "claude-sonnet-4.6"
        (clean.contains("opus") && (clean.contains("4") || clean.contains("4.6") || clean.contains("4-6"))) -> "claude-opus-4.6"
        clean.contains("gpt-oss") || clean.contains("120b") -> "gpt-oss-120b"
        clean.contains("2.5") && clean.contains("pro") -> "gemini-2.5-pro"
        clean.contains("argon") -> "gemini-4-argon"
        clean.contains("sonnet") -> "claude-sonnet"
        clean.contains("opus") -> "claude-opus"
        else -> clean.take(22)
    }
}

@Composable
fun PromptInputBar(
    selectedModel: String,
    selectedEffort: EffortLevel = EffortLevel.MEDIUM,
    isStreaming: Boolean,
    pendingAttachments: List<BufferItem> = emptyList(),
    inputText: String? = null,
    inputHistory: List<String> = emptyList(),
    sessionId: String = "",
    activeSubagents: List<AgentTaskInfo> = emptyList(),
    onCancelSubagent: ((String) -> Unit)? = null,
    onInputTextChange: ((String) -> Unit)? = null,
    onAttachClick: (() -> Unit)? = null,
    onFilesClick: () -> Unit = {},
    onGalleryClick: () -> Unit = {},
    onCameraClick: () -> Unit = {},
    onEnterPathClick: () -> Unit = {},
    onRemoveAttachment: (BufferItem) -> Unit,
    onClickAttachment: ((BufferItem) -> Unit)? = null,
    onSendMessage: (String, List<BufferItem>) -> Unit,
    onCancelStreaming: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onSlashCommand: ((SlashCommand) -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val haptic = LocalHapticFeedback.current

    val runningSubagents = remember(activeSubagents) {
        activeSubagents.filter {
            it.isRunning && it.id != "native_loop" && it.type != "main_agent" && it.name != "Основной агент" && it.name != "NativeAgentEngine"
        }
    }

    var selectedDropletTaskId by remember { mutableStateOf<String?>(null) }
    val activeDropletTask = remember(selectedDropletTaskId, activeSubagents, runningSubagents) {
        selectedDropletTaskId?.let { id ->
            runningSubagents.firstOrNull { it.id == id }
                ?: activeSubagents.firstOrNull { it.id == id }
        }
    }

    BackHandler(enabled = activeDropletTask != null) {
        selectedDropletTaskId = null
    }

    LaunchedEffect(runningSubagents, activeSubagents) {
        if (selectedDropletTaskId != null && activeDropletTask == null) {
            selectedDropletTaskId = null
        }
    }

    var internalTextInput by remember { mutableStateOf("") }
    val textInput = inputText ?: internalTextInput
    var historyIndex by remember { mutableStateOf(-1) }
    var savedDraft by remember { mutableStateOf("") }
    var isAttachMenuOpen by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val textOffsetY = remember { Animatable(0f) }

    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = textInput, selection = TextRange(textInput.length)))
    }

    LaunchedEffect(sessionId) {
        historyIndex = -1
        savedDraft = ""
    }

    LaunchedEffect(textInput) {
        if (textInput != textFieldValue.text) {
            textFieldValue = TextFieldValue(
                text = textInput,
                selection = TextRange(textInput.length)
            )
        }
    }

    val updateTextInput: (String) -> Unit = { newText ->
        if (selectedDropletTaskId != null) {
            selectedDropletTaskId = null
        }
        if (onInputTextChange != null) {
            onInputTextChange(newText)
        } else {
            internalTextInput = newText
        }
    }
    val canSend = textInput.isNotBlank() || pendingAttachments.isNotEmpty()

    val matchingCommands = remember(textInput) {
        if (textInput.startsWith("/")) {
            SlashCommands.filter(textInput)
        } else {
            emptyList()
        }
    }
    val isAutocompleteVisible = textInput.startsWith("/") && matchingCommands.isNotEmpty() && !textInput.contains(" ")


    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    var textBeforeSpeech by remember { mutableStateOf("") }

    val voiceManager = rememberVoiceToTextManager(
        onPartialResult = { partial ->
            if (partial.isNotBlank()) {
                val combined = if (textBeforeSpeech.isEmpty()) {
                    partial
                } else {
                    "$textBeforeSpeech $partial"
                }
                updateTextInput(combined)
            }
        },
        onFinalResult = { finalResult ->
            if (finalResult.isNotBlank()) {
                val combined = if (textBeforeSpeech.isEmpty()) {
                    finalResult
                } else {
                    "$textBeforeSpeech $finalResult"
                }
                updateTextInput(combined)
                textBeforeSpeech = combined
            }
        },
        onError = { errorMsg ->
            Toast.makeText(context, errorMsg, Toast.LENGTH_SHORT).show()
        }
    )

    val voiceState by voiceManager.state.collectAsState()

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasAudioPermission = isGranted
        if (isGranted) {
            textBeforeSpeech = textInput.trimEnd()
            voiceManager.startListening()
        } else {
            Toast.makeText(context, context.getString(R.string.voice_permission_required), Toast.LENGTH_SHORT).show()
        }
    }

    val normalizedRms = if (voiceState is VoiceState.Listening) {
        val rms = (voiceState as VoiceState.Listening).rmsDb
        ((rms + 2f) / 12f).coerceIn(0f, 1f)
    } else {
        0f
    }

    val pulseScale by animateFloatAsState(
        targetValue = if (voiceState is VoiceState.Listening) 1f + 0.16f * normalizedRms else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "micPulseScale"
    )

    val supportsEffort = modelSupportsEffort(selectedModel)
    val targetFraction = if (supportsEffort) {
        when (selectedEffort) {
            EffortLevel.LOW -> 0.25f
            EffortLevel.MEDIUM -> 0.55f
            EffortLevel.HIGH -> 0.85f
            EffortLevel.XHIGH -> 1.00f
        }
    } else {
        0.0f
    }

    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "effortProgress"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = isAutocompleteVisible,
            enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + slideInVertically(
                initialOffsetY = { it / 3 },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
            exit = fadeOut(spring(stiffness = Spring.StiffnessMediumLow)) + slideOutVertically(
                targetOffsetY = { it / 3 },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        ) {
            SlashCommandAutocompletePopup(
                commands = matchingCommands,
                onSelectCommand = { cmd ->
                    val filled = "${cmd.command} "
                    textFieldValue = TextFieldValue(
                        text = filled,
                        selection = TextRange(filled.length)
                    )
                    updateTextInput(filled)
                    focusRequester?.requestFocus()
                },
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        // Subagent Droplet Pop-up Card: Organic droplet emerging upwards from subagent badge
        AnimatedVisibility(
            visible = activeDropletTask != null,
            enter = slideInVertically(
                initialOffsetY = { it / 2 },
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + scaleIn(
                transformOrigin = TransformOrigin(0.1f, 1f),
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
            exit = slideOutVertically(
                targetOffsetY = { it / 2 },
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + scaleOut(
                transformOrigin = TransformOrigin(0.1f, 1f),
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeOut(
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        ) {
            if (activeDropletTask != null) {
                SubagentDropletCard(
                    task = activeDropletTask,
                    onDismiss = { selectedDropletTaskId = null },
                    onCancelTask = { id ->
                        if (selectedDropletTaskId == id) {
                            selectedDropletTaskId = null
                        }
                        onCancelSubagent?.invoke(id)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null
                ) {
                    if (selectedDropletTaskId != null) {
                        selectedDropletTaskId = null
                    }
                }
                .padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
        ) {
            // Paperclip expand panel: 4 compact buttons sliding in from top
            AnimatedVisibility(
                visible = isAttachMenuOpen,
                enter = expandVertically(
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(tween(140)),
                exit = shrinkVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeOut(tween(90))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AttachMenuPill(
                            icon = Icons.Default.FolderOpen,
                            label = stringResource(R.string.source_files),
                            onClick = {
                                isAttachMenuOpen = false
                                onFilesClick()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        AttachMenuPill(
                            icon = Icons.Default.Image,
                            label = stringResource(R.string.source_gallery),
                            onClick = {
                                isAttachMenuOpen = false
                                onGalleryClick()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        AttachMenuPill(
                            icon = Icons.Default.PhotoCamera,
                            label = stringResource(R.string.source_camera),
                            onClick = {
                                isAttachMenuOpen = false
                                onCameraClick()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        AttachMenuPill(
                            icon = Icons.Default.EditNote,
                            label = "путь",
                            onClick = {
                                isAttachMenuOpen = false
                                onEnterPathClick()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = colors.border)
                }
            }

            // Subagents always-visible panel (same styling as attach menu, vertically stacked, stop icon)
            AnimatedVisibility(
                visible = runningSubagents.isNotEmpty(),
                enter = expandVertically(
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(tween(140)),
                exit = shrinkVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeOut(tween(90))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFF59E0B))
                            )
                            Text(
                                text = "АКТИВНЫЕ СУБАГЕНТЫ",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textMuted,
                                letterSpacing = 0.8.sp
                            )
                        }
                        Text(
                            text = "${runningSubagents.size}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF59E0B)
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 160.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        runningSubagents.forEach { task ->
                            val isSelected = selectedDropletTaskId == task.id
                            val displayName = task.title.trim().ifBlank { task.role.trim() }.ifBlank { task.name.trim() }.ifBlank { task.id.take(12) }.ifBlank { "subagent" }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else colors.surfaceVariant)
                                    .border(
                                        1.dp,
                                        if (isSelected) colors.accent else colors.border,
                                        RoundedCornerShape(5.dp)
                                    )
                                    .tactileClickable(pressedScale = 0.98f) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedDropletTaskId = if (selectedDropletTaskId == task.id) null else task.id
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFF59E0B))
                                    )
                                    Text(
                                        text = displayName,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isSelected) colors.accent else colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFFEF4444).copy(alpha = 0.15f))
                                        .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                        .tactileClickable(pressedScale = 0.90f) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (selectedDropletTaskId == task.id) {
                                                selectedDropletTaskId = null
                                            }
                                            onCancelSubagent?.invoke(task.id)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = "Остановить",
                                        tint = Color(0xFFEF4444),
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = colors.border)
                }
            }

        // Horizontal strip of attached buffer items
        if (pendingAttachments.isNotEmpty()) {
            BufferAttachmentStrip(
                attachments = pendingAttachments,
                onRemoveAttachment = onRemoveAttachment,
                onClickAttachment = onClickAttachment
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        // Control chips: Model selection pill + Voice status badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
        ) {
            // Model Pill with effort progress fill in coin gold (#F59E0B)
            val coinFillColor = Color(0xFFF59E0B).copy(alpha = 0.25f)
            val coinAccentColor = Color(0xFFF59E0B)

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.surfaceVariant)
                    .drawWithContent {
                        if (supportsEffort && animatedFraction > 0f) {
                            val progressWidth = size.width * animatedFraction
                            drawRect(
                                color = coinFillColor,
                                size = androidx.compose.ui.geometry.Size(progressWidth, size.height)
                            )
                        }
                        drawContent()
                    }
                    .border(1.dp, if (supportsEffort) coinAccentColor.copy(alpha = 0.45f) else colors.border, RoundedCornerShape(5.dp))
                    .tactileClickable(pressedScale = 0.96f) {
                        if (selectedDropletTaskId != null) selectedDropletTaskId = null
                        onOpenModelSheet()
                    }
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
                        tint = coinAccentColor,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    val displayText = if (supportsEffort) {
                        "${formatShortModelName(selectedModel)} (${selectedEffort.label.lowercase()})"
                    } else {
                        formatShortModelName(selectedModel)
                    }
                    Text(
                        text = displayText,
                        color = colors.textPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            VoiceStatusBadge(voiceState = voiceState)
        }

        // Prompt input field and action buttons
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            // Attachment paperclip button (Drift Shell R_SMALL=5dp)
            val isPaperclipActive = isAttachMenuOpen || pendingAttachments.isNotEmpty() || runningSubagents.isNotEmpty()
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (isPaperclipActive) colors.accent.copy(alpha = 0.15f) else colors.surfaceVariant)
                    .border(
                        1.dp,
                        when {
                            isAttachMenuOpen -> colors.accent
                            runningSubagents.isNotEmpty() -> Color(0xFFF59E0B).copy(alpha = 0.5f)
                            else -> colors.border
                        },
                        RoundedCornerShape(5.dp)
                    )
                    .tactileClickable(pressedScale = 0.95f) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        isAttachMenuOpen = !isAttachMenuOpen
                        if (selectedDropletTaskId != null) selectedDropletTaskId = null
                        onAttachClick?.invoke()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = stringResource(R.string.attach_file),
                    tint = if (isPaperclipActive) colors.accent else colors.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
                if (runningSubagents.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF59E0B))
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            val currentInputHistory by rememberUpdatedState(inputHistory)
            val currentTextInput by rememberUpdatedState(textInput)
            val isSwipeHistoryEnabled = currentInputHistory.isNotEmpty()

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
                    .then(
                        if (isSwipeHistoryEnabled) {
                            Modifier.pointerInput(Unit) {
                                val swipeThresholdPx = 48.dp.toPx()
                                var dragAccumulator = 0f
                                var triggered = false
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        dragAccumulator = 0f
                                        triggered = false
                                    },
                                    onDragEnd = {
                                        dragAccumulator = 0f
                                        if (!triggered) {
                                            coroutineScope.launch {
                                                textOffsetY.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
                                            }
                                        }
                                        triggered = false
                                    },
                                    onDragCancel = {
                                        dragAccumulator = 0f
                                        coroutineScope.launch {
                                            textOffsetY.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
                                        }
                                        triggered = false
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        dragAccumulator += dragAmount
                                        if (!triggered) {
                                            val rubberBand = (dragAccumulator * 0.22f).coerceIn(-14f, 14f)
                                            coroutineScope.launch {
                                                textOffsetY.snapTo(rubberBand)
                                            }

                                            if (dragAccumulator >= swipeThresholdPx) {
                                                // Swipe down: navigate backwards in time to previous messages
                                                triggered = true
                                                val history = currentInputHistory
                                                if (history.isNotEmpty()) {
                                                    if (historyIndex == -1) {
                                                        savedDraft = currentTextInput
                                                    }
                                                    if (historyIndex + 1 < history.size) {
                                                        historyIndex++
                                                        val nextText = history[historyIndex]
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        coroutineScope.launch {
                                                            // Fluid spring entrance: slide exit 14dp, snap opposite, spring bounce to 0dp
                                                            textOffsetY.animateTo(14f, tween(30, easing = FastOutLinearInEasing))
                                                            textFieldValue = TextFieldValue(nextText, selection = TextRange(nextText.length))
                                                            updateTextInput(nextText)
                                                            textOffsetY.snapTo(-14f)
                                                            textOffsetY.animateTo(
                                                                0f,
                                                                spring(
                                                                    dampingRatio = 0.72f,
                                                                    stiffness = Spring.StiffnessMediumLow
                                                                )
                                                            )
                                                        }
                                                    } else {
                                                        coroutineScope.launch {
                                                            textOffsetY.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
                                                        }
                                                    }
                                                }
                                            } else if (dragAccumulator <= -swipeThresholdPx) {
                                                // Swipe up: navigate forward in time towards uncommitted draft
                                                triggered = true
                                                val history = currentInputHistory
                                                val targetText: String? = when {
                                                    historyIndex > 0 -> {
                                                        historyIndex--
                                                        history[historyIndex]
                                                    }
                                                    historyIndex == 0 -> {
                                                        historyIndex = -1
                                                        savedDraft
                                                    }
                                                    else -> null
                                                }

                                                if (targetText != null) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    coroutineScope.launch {
                                                        // Fluid spring entrance: slide exit 14dp, snap opposite, spring bounce to 0dp
                                                        textOffsetY.animateTo(-14f, tween(30, easing = FastOutLinearInEasing))
                                                        textFieldValue = TextFieldValue(targetText, selection = TextRange(targetText.length))
                                                        updateTextInput(targetText)
                                                        textOffsetY.snapTo(14f)
                                                        textOffsetY.animateTo(
                                                            0f,
                                                            spring(
                                                                dampingRatio = 0.72f,
                                                                stiffness = Spring.StiffnessMediumLow
                                                            )
                                                        )
                                                    }
                                                } else {
                                                    coroutineScope.launch {
                                                        textOffsetY.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            translationY = textOffsetY.value
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        BasicTextField(
                            value = textFieldValue,
                            onValueChange = { newVal ->
                                textFieldValue = newVal
                                if (newVal.text != textInput) {
                                    if (historyIndex != -1) {
                                        historyIndex = -1
                                    }
                                    savedDraft = newVal.text
                                    updateTextInput(newVal.text)
                                }
                            },
                            textStyle = TextStyle(
                                color = colors.textPrimary,
                                fontSize = 14.5.sp,
                                lineHeight = 19.sp
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
                            decorationBox = { innerTextField ->
                                if (textFieldValue.text.isEmpty()) {
                                    Text(
                                        text = if (pendingAttachments.isNotEmpty()) stringResource(R.string.prompt_hint_with_attachments) else stringResource(R.string.prompt_hint),
                                        color = colors.textMuted,
                                        fontSize = 14.sp
                                    )
                                }
                                innerTextField()
                            }
                        )
                    }

                    // Tactile history index tag (e.g. "[1/5]") when browsing prompt history
                    AnimatedVisibility(
                        visible = historyIndex >= 0 && inputHistory.isNotEmpty(),
                        enter = fadeIn(tween(120)) + scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)),
                        exit = fadeOut(tween(90)) + scaleOut(tween(90))
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.accent.copy(alpha = 0.14f))
                                .border(1.dp, colors.accent.copy(alpha = 0.45f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "${historyIndex + 1}/${inputHistory.size}",
                                color = colors.accent,
                                fontSize = 9.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Microphone button (Drift Shell R_SMALL=5dp, 1px line border)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .graphicsLayer {
                        scaleX = pulseScale
                        scaleY = pulseScale
                    }
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        when {
                            voiceState is VoiceState.Listening -> colors.accent
                            voiceState is VoiceState.Error -> Color(0xFFDC4646)
                            voiceState is VoiceState.Recognizing -> colors.accent.copy(alpha = 0.2f)
                            else -> colors.surfaceVariant
                        }
                    )
                    .border(
                        1.dp,
                        when {
                            voiceState is VoiceState.Listening -> colors.accent
                            voiceState is VoiceState.Error -> Color(0xFFDC4646)
                            voiceState is VoiceState.Recognizing -> colors.accent
                            else -> colors.border
                        },
                        RoundedCornerShape(5.dp)
                    )
                    .clickable {
                        when (voiceState) {
                            is VoiceState.Listening, is VoiceState.Recognizing -> {
                                voiceManager.stopListening()
                            }
                            else -> {
                                if (hasAudioPermission) {
                                    textBeforeSpeech = textInput.trimEnd()
                                    voiceManager.startListening()
                                } else {
                                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = stringResource(R.string.voice_input),
                    tint = when {
                        voiceState is VoiceState.Listening -> colors.onAccent
                        voiceState is VoiceState.Error -> Color.White
                        voiceState is VoiceState.Recognizing -> colors.accent
                        else -> colors.textPrimary
                    },
                    modifier = Modifier.size(17.dp)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            // Send / Stop button (Drift Shell R_SMALL=5dp) with tactile press scale 0.95f
            val showStopButton = isStreaming && !canSend
            val isButtonEnabled = isStreaming || canSend

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        when {
                            showStopButton -> Color(0xFFDC4646)
                            canSend -> colors.accent
                            else -> colors.surfaceVariant
                        }
                    )
                    .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                    .tactileClickable(
                        pressedScale = 0.95f,
                        enabled = isButtonEnabled
                    ) {
                        if (voiceState is VoiceState.Listening || voiceState is VoiceState.Recognizing) {
                            voiceManager.stopListening()
                        }
                        if (showStopButton) {
                            onCancelStreaming()
                        } else if (canSend) {
                            val textToSend = textInput
                            val attachmentsToSend = pendingAttachments.toList()
                            historyIndex = -1
                            savedDraft = ""
                            updateTextInput("")
                            onSendMessage(textToSend, attachmentsToSend)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (showStopButton) Icons.Default.Stop else Icons.Default.ArrowUpward,
                    contentDescription = if (showStopButton) stringResource(R.string.stop) else stringResource(R.string.send),
                    tint = when {
                        showStopButton -> Color.White
                        canSend -> colors.onAccent
                        else -> colors.textMuted
                    },
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
}

@Composable
private fun VoiceStatusBadge(
    voiceState: VoiceState,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current

    when (voiceState) {
        is VoiceState.Idle -> {}
        is VoiceState.Listening -> {
            val normalized = ((voiceState.rmsDb + 2f) / 12f).coerceIn(0f, 1f)
            val activeSegments = (normalized * 5).toInt().coerceIn(1, 5)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.surfaceVariant)
                    .border(1.dp, colors.accent.copy(alpha = 0.5f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier.height(10.dp)
                ) {
                    for (i in 1..5) {
                        val isLit = i <= activeSegments
                        val segmentHeight = (4 + i * 1.2f).dp
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(segmentHeight)
                                .clip(RoundedCornerShape(1.dp))
                                .background(if (isLit) colors.accent else colors.border)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.voice_listening),
                    color = colors.accent,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        is VoiceState.Recognizing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.surfaceVariant)
                    .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(colors.accent)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.voice_recognizing),
                    color = colors.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        is VoiceState.Error -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color(0xFFDC4646).copy(alpha = 0.15f))
                    .border(1.dp, Color(0xFFDC4646), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(Color(0xFFDC4646))
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = voiceState.message,
                    color = Color(0xFFDC4646),
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun AttachMenuPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    Row(
        modifier = modifier
            .height(29.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceVariant)
            .border(1.dp, colors.border, RoundedCornerShape(6.dp))
            .tactileClickable(pressedScale = 0.94f) { onClick() }
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(13.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            color = colors.textPrimary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
