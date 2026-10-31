package dev.borich.agydroid.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.R
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole

// Drift Shell RS style color constants
private val DriftCard = Color(0xFF13151A)
private val DriftCardHi = Color(0xFF191C24)
private val DriftBorder = Color(0xFF23262E)
private val DriftText = Color(0xFFE8EAF0)
private val DriftMuted = Color(0xFF7E8594)
private val DriftAccent = Color(0xFF7AA2F7)

@Composable
fun MessageCard(
    message: ChatMessage,
    onToggleThinking: () -> Unit,
    onClickBufferItem: (BufferItem) -> Unit = {},
    onOpenBufferItemExternal: (BufferItem) -> Unit = {},
    onShareBufferItem: (BufferItem) -> Unit = {},
    onEditPrompt: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isUser = message.role == MessageRole.USER
    val attachments = message.safeAttachments
    val toolCalls = message.safeToolCalls

    if (isUser) {
        // User Message: Drift Shell minimalist right-aligned bubble
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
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
                            onClickPreview = onClickBufferItem,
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
                            .background(DriftCard)
                            .border(1.dp, DriftBorder, RoundedCornerShape(8.dp))
                            .padding(horizontal = 13.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = message.content,
                            color = DriftText,
                            fontSize = 14.5.sp,
                            lineHeight = 20.sp
                        )
                    }

                    // Action bar: Below the bubble, aligned right, compact 22dp buttons
                    Row(
                        modifier = Modifier
                            .padding(top = 4.dp, end = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Pencil Button: Copies to input bar without rolling back/deleting chat
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(DriftCardHi)
                                .border(1.dp, DriftBorder, RoundedCornerShape(5.dp))
                                .clickable {
                                    onEditPrompt?.invoke(message.content)
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("prompt", message.content))
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.prompt_copied_to_edit),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit_prompt),
                                tint = DriftMuted,
                                modifier = Modifier.size(13.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        // Copy Button: Copies message text to clipboard
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(DriftCardHi)
                                .border(1.dp, DriftBorder, RoundedCornerShape(5.dp))
                                .clickable {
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
                                tint = DriftMuted,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    } else {
        // Assistant Message: Clean Drift Shell layout with smooth fade/slide streaming
        var isVisible by rememberSaveable(message.id) { mutableStateOf(false) }
        LaunchedEffect(message.id) {
            isVisible = true
        }

        AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(
                animationSpec = tween(durationMillis = 300, easing = LinearOutSlowInEasing)
            ) + slideInVertically(
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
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
                Column(modifier = Modifier.fillMaxWidth()) {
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

                    // Tool executions
                    toolCalls.forEach { tool ->
                        ToolCard(
                            tool = tool,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }

                    // Assistant message content
                    if (message.content.isNotEmpty() || message.isStreaming) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                        ) {
                            if (message.content.isEmpty() && message.isStreaming) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.thinking),
                                        color = DriftMuted,
                                        fontSize = 13.5.sp,
                                        fontStyle = FontStyle.Italic
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val infiniteTransition = rememberInfiniteTransition(label = "streamPulse")
                                    val streamAlpha by infiniteTransition.animateFloat(
                                        initialValue = 0.3f,
                                        targetValue = 1f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(600, easing = FastOutSlowInEasing),
                                            repeatMode = RepeatMode.Reverse
                                        ),
                                        label = "streamAlpha"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(DriftAccent.copy(alpha = streamAlpha))
                                    )
                                }
                            } else {
                                MarkdownContent(content = message.content)
                            }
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
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(DriftCardHi)
                                    .border(1.dp, DriftBorder, RoundedCornerShape(5.dp))
                                    .clickable {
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
                                    tint = DriftMuted,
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
                                onClickPreview = onClickBufferItem,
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
}
