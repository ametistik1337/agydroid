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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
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

// Drift Shell RS style constants
private val DriftCard = Color(0xFF13151A)
private val DriftCardHi = Color(0xFF191C24)
private val DriftBorder = Color(0xFF23262E)
private val DriftText = Color(0xFFE8EAF0)
private val DriftMuted = Color(0xFF7E8594)
private val DriftAccent = Color(0xFF7AA2F7)
private val DriftFill = Color(0xFF2A2E39)

fun formatShortModelName(modelId: String): String {
    val lower = modelId.lowercase()
    return when {
        lower.contains("3.8") -> "gemini-3.8"
        lower.contains("gemini-3") || lower.contains("gemini-3.0") -> "gemini-3"
        lower.contains("2.5") -> "gemini-2.5"
        lower.contains("sonnet") -> "claude-sonnet"
        lower.contains("opus") -> "claude-opus"
        lower.contains("gpt-oss") || lower.contains("120b") -> "gpt-oss-120b"
        else -> modelId.take(12)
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

    val supportsEffort = selectedModel.contains("3.8")
    val targetFraction = if (supportsEffort) {
        when (selectedEffort) {
            EffortLevel.LOW -> 0.33f
            EffortLevel.MEDIUM -> 0.66f
            EffortLevel.HIGH -> 1.00f
        }
    } else {
        0.0f
    }

    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "effortProgress"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(DriftCard)
            .border(1.dp, DriftBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Horizontal strip of attached buffer items
        if (pendingAttachments.isNotEmpty()) {
            BufferAttachmentStrip(
                attachments = pendingAttachments,
                onRemoveAttachment = onRemoveAttachment,
                onClickAttachment = onClickAttachment
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        // Control chips: Model selection pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 6.dp)
        ) {
            // Model Pill with effort progress fill (lighter gray from left to right)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(DriftCardHi)
                    .drawWithContent {
                        if (supportsEffort && animatedFraction > 0f) {
                            val progressWidth = size.width * animatedFraction
                            drawRect(
                                color = DriftFill,
                                size = androidx.compose.ui.geometry.Size(progressWidth, size.height)
                            )
                        }
                        drawContent()
                    }
                    .border(1.dp, DriftBorder, RoundedCornerShape(5.dp))
                    .clickable { onOpenModelSheet() }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
                        tint = DriftAccent,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = formatShortModelName(selectedModel),
                        color = DriftText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Prompt input field and action buttons
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            // Attachment paperclip button (Drift Shell R_SMALL=5dp)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (pendingAttachments.isNotEmpty()) DriftAccent.copy(alpha = 0.15f) else DriftCardHi)
                    .border(1.dp, DriftBorder, RoundedCornerShape(5.dp))
                    .clickable { onAttachClick() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = stringResource(R.string.attach_file),
                    tint = if (pendingAttachments.isNotEmpty()) DriftAccent else DriftText,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            BasicTextField(
                value = textInput,
                onValueChange = { updateTextInput(it) },
                textStyle = TextStyle(
                    color = DriftText,
                    fontSize = 14.5.sp,
                    lineHeight = 19.sp
                ),
                cursorBrush = SolidColor(DriftAccent),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                decorationBox = { innerTextField ->
                    if (textInput.isEmpty()) {
                        Text(
                            text = if (pendingAttachments.isNotEmpty()) stringResource(R.string.prompt_hint_with_attachments) else stringResource(R.string.prompt_hint),
                            color = DriftMuted,
                            fontSize = 14.sp
                        )
                    }
                    innerTextField()
                }
            )

            // Send / Stop button (Drift Shell R_SMALL=5dp)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        if (isStreaming) Color(0xFFDC4646)
                        else if (canSend) DriftAccent
                        else DriftCardHi
                    )
                    .border(1.dp, DriftBorder, RoundedCornerShape(5.dp))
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
                    tint = if (isStreaming) Color.White else if (canSend) Color(0xFF0A0B0E) else DriftMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
