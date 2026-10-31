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
import dev.borich.agydroid.ui.theme.GeminiBlue
import dev.borich.agydroid.ui.theme.TextMuted
import dev.borich.agydroid.ui.theme.TextSecondary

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
        // User Message: Sleek right-aligned bubble without avatar
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.Top
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.widthIn(max = 320.dp)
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

                if (message.content.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(
                                RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = 16.dp,
                                    bottomEnd = 4.dp
                                )
                            )
                            .background(Color(0xFF161B26))
                            .border(
                                1.dp,
                                Color(0xFF242C3D),
                                RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = 16.dp,
                                    bottomEnd = 4.dp
                                )
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(min = 96.dp)
                                .padding(start = 10.dp, top = 6.dp, end = 8.dp, bottom = 8.dp)
                        ) {
                            // Top corner action: Edit button
                            Row(
                                modifier = Modifier.align(Alignment.End),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF202738))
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
                                        tint = TextSecondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }

                            // Message content: shifted slightly left (start padding 0dp inside Column that has start=10dp, reduced from previous 14dp)
                            Text(
                                text = message.content,
                                color = Color.White,
                                fontSize = 14.5.sp,
                                lineHeight = 20.sp,
                                modifier = Modifier
                                    .align(Alignment.Start)
                                    .padding(start = 0.dp, end = 4.dp, top = 2.dp, bottom = 4.dp)
                            )

                            // Bottom corner action: Copy button + bottom-right padding/spacer
                            Row(
                                modifier = Modifier.align(Alignment.End),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF202738))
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
                                        tint = TextSecondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp)) // padding/spacer in the right bottom corner so content does not stick to edge
                            }
                            Spacer(modifier = Modifier.height(2.dp)) // vertical spacer at bottom so content does not stick to bottom edge
                        }
                    }
                }
            }
        }
    } else {
        // Assistant Message: Clean layout with smooth appearance/streaming animation
        var isVisible by rememberSaveable(message.id) { mutableStateOf(false) }
        LaunchedEffect(message.id) {
            isVisible = true
        }

        AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(
                animationSpec = tween(durationMillis = 350, easing = LinearOutSlowInEasing)
            ) + slideInVertically(
                animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
                initialOffsetY = { fullHeight -> fullHeight / 6 }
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

                    // Assistant message content rendered in Markdown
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
                                        color = TextMuted,
                                        fontSize = 14.sp,
                                        fontStyle = FontStyle.Italic
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val infiniteTransition = rememberInfiniteTransition(label = "assistantStreamPulse")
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
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(GeminiBlue.copy(alpha = streamAlpha))
                                    )
                                }
                            } else {
                                MarkdownContent(content = message.content)
                            }
                        }
                    }

                    // Assistant bottom action row: Copy button with right-bottom padding/spacer
                    if (message.content.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF202738))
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
                                    tint = TextSecondary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp)) // padding/spacer in the right bottom corner
                        }
                    }

                    // Assistant generated files / artifacts (images, code, video, presentations, archives)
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
