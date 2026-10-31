package dev.borich.agydroid.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.borich.agydroid.R
import dev.borich.agydroid.ui.theme.LocalAppColors

data class QuestionData(
    val id: String = java.util.UUID.randomUUID().toString(),
    val question: String,
    val options: List<String>,
    val isMultiSelect: Boolean = false
)

@Composable
fun AskQuestionDialog(
    questionData: QuestionData,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val isMulti = questionData.isMultiSelect

    val selectedOptions = remember { mutableStateOf(setOf<String>()) }
    var writeInText by remember { mutableStateOf("") }
    var isWriteInSelected by remember { mutableStateOf(false) }

    val canSubmit = selectedOptions.value.isNotEmpty() || (isWriteInSelected && writeInText.isNotBlank())

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 440.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isMulti) "[QUESTION: МНОЖЕСТВЕННЫЙ ВЫБОР]" else "[QUESTION: ОДИНОЧНЫЙ ВЫБОР]",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.accent,
                            letterSpacing = 0.8.sp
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
                            contentDescription = stringResource(R.string.close),
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Question Title Card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = questionData.question,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        lineHeight = 19.sp
                    )
                }

                // Options List
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = if (isMulti) "ВЫБЕРИТЕ ВАРИАНТЫ (ОДИН ИЛИ НЕСКОЛЬКО):" else "ВЫБЕРИТЕ ВАРИАНТ:",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textMuted,
                        letterSpacing = 0.8.sp
                    )

                    // Agent provided options
                    questionData.options.forEach { opt ->
                        val isSelected = selectedOptions.value.contains(opt)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isSelected) colors.accent.copy(alpha = 0.14f) else colors.surfaceVariant)
                                .border(
                                    1.dp,
                                    if (isSelected) colors.accent else colors.border,
                                    RoundedCornerShape(5.dp)
                                )
                                .tactileClickable(pressedScale = 0.98f) {
                                    if (isMulti) {
                                        val updated = selectedOptions.value.toMutableSet()
                                        if (isSelected) updated.remove(opt) else updated.add(opt)
                                        selectedOptions.value = updated
                                    } else {
                                        selectedOptions.value = setOf(opt)
                                        isWriteInSelected = false
                                    }
                                }
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(if (isMulti) RoundedCornerShape(4.dp) else CircleShape)
                                        .background(if (isSelected) colors.accent else colors.surface)
                                        .border(
                                            1.dp,
                                            if (isSelected) colors.accent else colors.border,
                                            if (isMulti) RoundedCornerShape(4.dp) else CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = colors.onAccent,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = opt,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) colors.textPrimary else colors.textPrimary.copy(alpha = 0.85f),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // Write-In Option ALWAYS as the LAST item in the menu
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (isWriteInSelected) colors.accent.copy(alpha = 0.14f) else colors.surfaceVariant)
                            .border(
                                1.dp,
                                if (isWriteInSelected) colors.accent else colors.border,
                                RoundedCornerShape(5.dp)
                            )
                            .tactileClickable(pressedScale = 0.98f) {
                                if (isMulti) {
                                    isWriteInSelected = !isWriteInSelected
                                } else {
                                    isWriteInSelected = true
                                    selectedOptions.value = emptySet()
                                }
                            }
                            .padding(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(if (isMulti) RoundedCornerShape(4.dp) else CircleShape)
                                        .background(if (isWriteInSelected) colors.accent else colors.surface)
                                        .border(
                                            1.dp,
                                            if (isWriteInSelected) colors.accent else colors.border,
                                            if (isMulti) RoundedCornerShape(4.dp) else CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isWriteInSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = colors.onAccent,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = "Свой вариант ответа (Write-in):",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isWriteInSelected) colors.accent else colors.textPrimary
                                )
                            }

                            if (isWriteInSelected) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(colors.surface)
                                        .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    if (writeInText.isEmpty()) {
                                        Text(
                                            text = "Введите ваш ответ здесь...",
                                            fontSize = 11.5.sp,
                                            color = colors.textMuted
                                        )
                                    }
                                    BasicTextField(
                                        value = writeInText,
                                        onValueChange = { writeInText = it },
                                        textStyle = TextStyle(
                                            color = colors.textPrimary,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        cursorBrush = SolidColor(colors.accent),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }

                // Action Buttons: Submit strictly upon clicking Confirm button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.95f) { onDismiss() }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Пропустить",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1.5f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (canSubmit) colors.accent else colors.surfaceVariant)
                            .border(1.dp, if (canSubmit) colors.accent else colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = if (canSubmit) 0.95f else 1f) {
                                if (canSubmit) {
                                    val finalAnswers = mutableListOf<String>()
                                    finalAnswers.addAll(selectedOptions.value)
                                    if (isWriteInSelected && writeInText.isNotBlank()) {
                                        finalAnswers.add(writeInText.trim())
                                    }
                                    onConfirm(finalAnswers)
                                }
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Подтвердить",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (canSubmit) colors.onAccent else colors.textMuted
                        )
                    }
                }
            }
        }
    }
}
