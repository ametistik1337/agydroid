package dev.borich.agydroid.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.R
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.ui.theme.BorderDark
import dev.borich.agydroid.ui.theme.GeminiBlue
import dev.borich.agydroid.ui.theme.GeminiCyan
import dev.borich.agydroid.ui.theme.SurfaceDark
import dev.borich.agydroid.ui.theme.SurfaceVariantDark
import dev.borich.agydroid.ui.theme.TextMuted
import dev.borich.agydroid.ui.theme.TextPrimary
import dev.borich.agydroid.ui.theme.TextSecondary

fun formatShortModelName(modelId: String): String {
    val lower = modelId.lowercase()
    return when {
        lower.contains("3.8") -> "gemini-3.8"
        lower.contains("gemini-3") || lower.contains("gemini-3.0") -> "gemini-3"
        lower.contains("2.5") -> "gemini-2.5"
        lower.contains("sonnet") -> "sonnet-4.6"
        lower.contains("opus") -> "opus-4.6"
        lower.contains("gpt-oss") || lower.contains("120b") -> "gpt-oss-120b"
        else -> {
            val cleaned = lower
                .replace(Regex("-(high|medium|low|thinking|preview)"), "")
                .replace(Regex("-flash.*"), "")
            cleaned.ifBlank { modelId }
        }
    }
}

@Composable
fun PromptInputBar(
    selectedModel: String,
    selectedEffort: EffortLevel = EffortLevel.MEDIUM,
    isStreaming: Boolean,
    pendingAttachments: List<BufferItem> = emptyList(),
    inputText: String? = null,
    onInputTextChange: ((String) -> Unit)? = null,
    onAttachClick: () -> Unit,
    onRemoveAttachment: (BufferItem) -> Unit,
    onClickAttachment: ((BufferItem) -> Unit)? = null,
    onSendMessage: (String, List<BufferItem>) -> Unit,
    onCancelStreaming: () -> Unit,
    onOpenModelSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    var internalTextInput by remember { mutableStateOf("") }
    val textInput = inputText ?: internalTextInput
    val updateTextInput: (String) -> Unit = { newText ->
        if (onInputTextChange != null) {
            onInputTextChange(newText)
        } else {
            internalTextInput = newText
        }
    }
    val canSend = textInput.isNotBlank() || pendingAttachments.isNotEmpty()

    val effortFraction = when (selectedEffort) {
        EffortLevel.LOW -> 0.20f
        EffortLevel.MEDIUM -> 0.40f
        EffortLevel.HIGH -> 0.60f
        EffortLevel.XHIGH -> 0.80f
        EffortLevel.MAX -> 1.00f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = effortFraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "effortProgress"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SurfaceDark)
            .border(1.dp, BorderDark, RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        // Horizontal strip of attached buffer items
        if (pendingAttachments.isNotEmpty()) {
            BufferAttachmentStrip(
                attachments = pendingAttachments,
                onRemoveAttachment = onRemoveAttachment,
                onClickAttachment = onClickAttachment
            )
        }

        // Control chips: Model selection
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            // Model Pill with effort progress fill
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceVariantDark)
                    .drawWithContent {
                        val progressWidth = size.width * animatedFraction
                        drawRect(
                            color = Color(0xFF323238),
                            size = androidx.compose.ui.geometry.Size(progressWidth, size.height)
                        )
                        drawContent()
                    }
                    .border(1.dp, BorderDark, RoundedCornerShape(12.dp))
                    .clickable { onOpenModelSheet() }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
                        tint = GeminiCyan,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = formatShortModelName(selectedModel),
                        color = TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Prompt input field and action button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            // Dedicated Paperclip / Buffer attachment button
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (pendingAttachments.isNotEmpty()) GeminiCyan.copy(alpha = 0.2f) else SurfaceVariantDark)
                    .clickable { onAttachClick() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = stringResource(R.string.attach_file),
                    tint = if (pendingAttachments.isNotEmpty()) GeminiCyan else TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            BasicTextField(
                value = textInput,
                onValueChange = { updateTextInput(it) },
                textStyle = TextStyle(
                    color = TextPrimary,
                    fontSize = 15.sp,
                    lineHeight = 20.sp
                ),
                cursorBrush = SolidColor(GeminiBlue),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                decorationBox = { innerTextField ->
                    if (textInput.isEmpty()) {
                        Text(
                            text = if (pendingAttachments.isNotEmpty()) stringResource(R.string.prompt_hint_with_attachments) else stringResource(R.string.prompt_hint),
                            color = TextMuted,
                            fontSize = 15.sp
                        )
                    }
                    innerTextField()
                }
            )

            // Send / Stop button
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (isStreaming) Color(0xFFEF4444)
                        else if (canSend) GeminiBlue
                        else Color(0xFF1E1E1E)
                    )
                .clickable {
                    if (isStreaming) {
                        onCancelStreaming()
                    } else if (canSend) {
                        onSendMessage(textInput, pendingAttachments)
                        updateTextInput("")
                    }
                },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isStreaming) Icons.Default.Stop else Icons.Default.ArrowUpward,
                    contentDescription = if (isStreaming) stringResource(R.string.stop) else stringResource(R.string.send),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
