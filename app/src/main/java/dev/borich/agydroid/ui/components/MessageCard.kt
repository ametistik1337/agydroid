package dev.borich.agydroid.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.R
import dev.borich.agydroid.model.BufferFileType
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.ui.theme.LocalAppColors

@Composable
fun MessageCard(
    message: ChatMessage,
    verbosity: String = "medium",
    onToggleThinking: () -> Unit,
    onClickBufferItem: (BufferItem) -> Unit = {},
    onOpenBufferItemExternal: (BufferItem) -> Unit = {},
    onShareBufferItem: (BufferItem) -> Unit = {},
    onEditPrompt: ((String) -> Unit)? = null,
    onRequestRewind: ((ChatMessage) -> Unit)? = null,
    onApproveTool: ((ToolCallInfo) -> Unit)? = null,
    onRejectTool: ((ToolCallInfo) -> Unit)? = null,
    onQuoteText: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current

    if (message.isCompactionDivider) {
        CompactedChatDivider(isCompacting = message.isCompacting, modifier = modifier)
        return
    }

    if (message.role == MessageRole.SYSTEM) {
        // SYSTEM messages are internal orchestration / wakeup metadata, never display as chat bubbles
        return
    }

    val isUser = message.role == MessageRole.USER
    val attachments = message.safeAttachments
    val toolCalls = message.safeToolCalls
    var previewImage by remember { mutableStateOf<Pair<String, String>?>(null) }

    if (isUser) {
        // User Message: Drift Shell minimalist right-aligned bubble with tactile spring entrance
        val isRecent = remember(message.id) { (System.currentTimeMillis() - message.timestamp) < 2500L }
        var hasAnimated by rememberSaveable(message.id) { mutableStateOf(!isRecent) }
        val animProgress = remember { Animatable(if (hasAnimated) 1f else 0f) }

        LaunchedEffect(message.id) {
            if (!hasAnimated) {
                animProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                hasAnimated = true
            }
        }

        val density = LocalDensity.current
        val offsetYPx = with(density) { 24.dp.toPx() }

        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .graphicsLayer {
                    val progress = animProgress.value
                    alpha = progress.coerceIn(0f, 1f)
                    val currentScale = 0.96f + (0.04f * progress)
                    scaleX = currentScale
                    scaleY = currentScale
                    translationY = (1f - progress) * offsetYPx
                },
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.Top
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.widthIn(max = 330.dp)
            ) {
                // User attachments (photos, documents)
                if (attachments.isNotEmpty()) {
                    attachments.forEach { item ->
                        BufferItemCard(
                            item = item,
                            onClickPreview = { clicked ->
                                if (clicked.fileType == BufferFileType.IMAGE) {
                                    previewImage = Pair(clicked.path, clicked.name)
                                } else {
                                    onClickBufferItem(clicked)
                                }
                            },
                            onOpenExternal = onOpenBufferItemExternal,
                            onShare = onShareBufferItem,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                }

                // Bubble container: Clean flat card without buttons inside pushing text
                if (message.content.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .padding(horizontal = 13.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = message.content,
                            color = colors.textPrimary,
                            fontSize = 14.5.sp,
                            lineHeight = 20.sp
                        )
                    }

                    // Action bar: Below the bubble, aligned right, compact 24dp buttons, R_SMALL=5dp
                    Row(
                        modifier = Modifier
                            .padding(top = 4.dp, end = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Pencil Button: Requests rewind & edit with confirmation dialog
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) {
                                    if (onRequestRewind != null) {
                                        onRequestRewind(message)
                                    } else {
                                        onEditPrompt?.invoke(message.content)
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("prompt", message.content))
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.prompt_copied_to_edit),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit_and_rewind),
                                tint = colors.textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        // Copy Button: Copies message text to clipboard
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("message", message.content))
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.copied_to_clipboard),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.copy),
                                tint = colors.textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    } else {
        // Assistant Message: Clean Drift Shell layout with fast spring entrance
        val view = LocalView.current
        val quoteTextToolbar = remember(view, onQuoteText) {
            QuoteTextToolbar(view) { quoted ->
                onQuoteText?.invoke(quoted)
            }
        }
        var isVisible by rememberSaveable(message.id) { mutableStateOf(false) }
        LaunchedEffect(message.id) {
            isVisible = true
        }

        AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + slideInVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                initialOffsetY = { fullHeight -> fullHeight / 8 }
            )
        ) {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = spring(
                                dampingRatio = 0.85f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                ) {
                    // Thinking block
                    if (!message.thinking.isNullOrEmpty()) {
                        ThinkingCard(
                            thinkingText = message.thinking,
                            isCollapsed = message.isThinkingCollapsed,
                            isStreaming = message.isStreaming,
                            onToggleCollapse = onToggleThinking,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }

                    // Chronological segments (interleaved text & tool clusters)
                    val segments = remember(message.content, toolCalls, message.isStreaming) {
                        partitionMessageSegments(
                            content = message.content,
                            toolCalls = toolCalls,
                            isStreaming = message.isStreaming
                        )
                    }

                    segments.forEach { segment ->
                        when (segment) {
                            is MessageSegment.ToolCluster -> {
                                RenderToolCluster(
                                    tools = segment.tools,
                                    verbosity = verbosity,
                                    onApprove = onApproveTool,
                                    onReject = onRejectTool
                                )
                            }
                            is MessageSegment.Text -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateContentSize(
                                            animationSpec = spring(
                                                dampingRatio = 0.85f,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                        .padding(vertical = 2.dp)
                                ) {
                                    if (segment.content.isEmpty() && segment.isStreaming) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.thinking),
                                                color = colors.textMuted,
                                                fontSize = 13.5.sp,
                                                fontStyle = FontStyle.Italic
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            StreamingCursor(height = 14.dp)
                                        }
                                    } else if (segment.content.isNotEmpty()) {
                                        CompositionLocalProvider(
                                            LocalTextToolbar provides quoteTextToolbar
                                        ) {
                                            SelectionContainer {
                                                MarkdownContent(
                                                    content = segment.content,
                                                    isStreaming = segment.isStreaming,
                                                    onImageClick = { src, alt ->
                                                        previewImage = Pair(src, alt)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // System notice: Canceled by user
                    if (message.isCanceled) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent)
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = stringResource(R.string.user_canceled),
                                color = colors.textMuted,
                                fontSize = 12.5.sp,
                                fontStyle = FontStyle.Italic
                            )
                        }
                    }

                    // Assistant action bar: Below the message, aligned left with padding
                    if (message.content.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.Start,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Undo / Rewind Button: Triggers rewind confirmation dialog
                            if (onRequestRewind != null) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(colors.surfaceVariant)
                                        .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                        .tactileClickable(pressedScale = 0.95f) {
                                            onRequestRewind(message)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Undo,
                                        contentDescription = stringResource(R.string.rewind_to_here),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(6.dp))
                            }

                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.surfaceVariant)
                                    .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                    .tactileClickable(pressedScale = 0.95f) {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("assistant message", message.content))
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.copied_to_clipboard),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = stringResource(R.string.copy),
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }

                    // Assistant generated files / attachments
                    if (attachments.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        attachments.forEach { item ->
                            BufferItemCard(
                                item = item,
                                onClickPreview = { clicked ->
                                    if (clicked.fileType == BufferFileType.IMAGE) {
                                        previewImage = Pair(clicked.path, clicked.name)
                                    } else {
                                        onClickBufferItem(clicked)
                                    }
                                },
                                onOpenExternal = onOpenBufferItemExternal,
                                onShare = onShareBufferItem,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    previewImage?.let { (src, alt) ->
        FullScreenImageDialog(
            source = src,
            alt = alt,
            onDismiss = { previewImage = null }
        )
    }
}

@Composable
private fun RenderToolCluster(
    tools: List<ToolCallInfo>,
    verbosity: String,
    onApprove: ((ToolCallInfo) -> Unit)?,
    onReject: ((ToolCallInfo) -> Unit)?,
    modifier: Modifier = Modifier
) {
    if (tools.isEmpty()) return

    when (verbosity.lowercase()) {
        "low" -> {
            StackedLowVerboseToolCard(
                tools = tools,
                onApprove = onApprove,
                onReject = onReject,
                modifier = modifier.padding(bottom = 6.dp)
            )
        }
        "high" -> {
            tools.forEach { tool ->
                ToolCard(
                    tool = tool,
                    onApprove = onApprove,
                    onReject = onReject,
                    modifier = modifier.padding(bottom = 6.dp)
                )
            }
        }
        else -> { // "medium" (original CLI default)
            GroupedMediumVerboseToolCards(
                tools = tools,
                onApprove = onApprove,
                onReject = onReject,
                modifier = modifier.padding(bottom = 6.dp)
            )
        }
    }
}

@Composable
fun CompactedChatDivider(
    isCompacting: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val infiniteTransition = rememberInfiniteTransition(label = "compactionPulse")
    val alphaAnim by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "compactionLineAlpha"
    )

    val lineColor = if (isCompacting) colors.accent.copy(alpha = alphaAnim) else colors.border

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(lineColor)
        )
        Box(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceVariant)
                .border(
                    1.dp,
                    if (isCompacting) colors.accent.copy(alpha = alphaAnim) else colors.border,
                    RoundedCornerShape(4.dp)
                )
                .padding(horizontal = 10.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isCompacting) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = alphaAnim))
                    )
                }
                Text(
                    text = if (isCompacting) "COMPACTING..." else "── COMPACTED ──",
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = if (isCompacting) colors.accent else colors.textMuted,
                    letterSpacing = 1.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(lineColor)
        )
    }
}
