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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.R
import dev.borich.agydroid.ui.theme.LocalAppColors
import java.io.File

/**
 * Drift Shell RS styled modal directory picker for project workspace selection.
 * Supports root fallback for restricted locations (/data/local/tmp, app private storage).
 */
@Composable
fun ProjectPickerModalDialog(
    initialPath: String,
    recentPaths: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSelectWorkspace: (String) -> Unit
) {
    val colors = LocalAppColors.current
    val context = androidx.compose.ui.platform.LocalContext.current

    var currentPath by remember(initialPath) {
        val fallbackRoot = if (dev.borich.agydroid.root.RootShellManager.detectRoot(false).isGranted) {
            "/agents"
        } else {
            dev.borich.agydroid.util.StorageAccessHelper.getAccessibleWorkspace(context)
        }
        val f = File(initialPath.ifBlank { fallbackRoot })
        mutableStateOf(if (f.exists()) f.absolutePath else fallbackRoot)
    }
    var pathInputText by remember(currentPath) { mutableStateOf(currentPath) }
    var folderList by remember { mutableStateOf<List<String>>(emptyList()) }
    var showNewFolderInput by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun refreshFolders(path: String) {
        errorMessage = null
        try {
            val dir = File(path)
            if (dir.exists() && dir.canRead()) {
                val subs = dir.listFiles { f -> f.isDirectory }
                    ?.map { it.name }
                    ?.sortedWith(String.CASE_INSENSITIVE_ORDER)
                    ?: emptyList()
                folderList = subs
            } else {
                // Root fallback using RootShellManager
                val res = dev.borich.agydroid.root.RootShellManager.execute("ls -1p \"$path\" 2>&1")
                if (res.isSuccess) {
                    val lines = res.stdout.lines()
                        .filter { it.endsWith("/") }
                        .map { it.removeSuffix("/") }
                        .filter { it.isNotBlank() && !it.startsWith("ls:") }
                        .sortedWith(String.CASE_INSENSITIVE_ORDER)
                    folderList = lines
                } else {
                    folderList = emptyList()
                    errorMessage = if (res.stderr.isNotBlank()) res.stderr else "Ошибка доступа к каталогу"
                }
            }
        } catch (e: Exception) {
            folderList = emptyList()
            errorMessage = e.message
        }
    }

    LaunchedEffect(currentPath) {
        pathInputText = currentPath
        refreshFolders(currentPath)
    }

    val quickBookmarks = remember(recentPaths) {
        val standard = listOf("/agents", "/agents/projects", "/data/local/tmp", "/sdcard")
        (recentPaths + standard).distinct().filter { it.isNotBlank() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ВЫБОР ПРОЕКТА (WORKSPACE)",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.textPrimary,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = "Основная рабочая папка для агента",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = colors.textMuted
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.95f) { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Quick bookmarks horizontal chips
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(quickBookmarks) { bPath ->
                        val isCurrent = currentPath == bPath
                        val label = when (bPath) {
                            "/agents" -> "agents"
                            "/agents/projects" -> "projects"
                            "/sdcard" -> "sdcard"
                            "/sdcard/Download" -> "Download"
                            "/sdcard/Documents" -> "Documents"
                            "/data/local/tmp" -> "local/tmp"
                            else -> File(bPath).name.ifEmpty { bPath }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (isCurrent) colors.accent.copy(alpha = 0.16f) else colors.surfaceVariant)
                                .border(1.dp, if (isCurrent) colors.accent else colors.border, RoundedCornerShape(4.dp))
                                .tactileClickable(pressedScale = 0.95f) {
                                    currentPath = bPath
                                }
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) colors.accent else colors.textPrimary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Path navigation bar: UP button + Editable Path Input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val parentFile = File(currentPath).parentFile
                    val canGoUp = parentFile != null && currentPath != "/"
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (canGoUp) colors.surfaceVariant else colors.surface)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .then(
                                if (canGoUp) {
                                    Modifier.tactileClickable(pressedScale = 0.95f) {
                                        currentPath = parentFile?.absolutePath ?: "/"
                                    }
                                } else Modifier
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Наверх",
                            tint = if (canGoUp) colors.textPrimary else colors.textMuted.copy(alpha = 0.4f),
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = pathInputText,
                            onValueChange = { pathInputText = it },
                            textStyle = TextStyle(
                                color = colors.textPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    val trimmed = pathInputText.trim()
                                    if (trimmed.isNotEmpty()) {
                                        currentPath = trimmed
                                    }
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Apply typed path button
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .border(1.dp, colors.accent.copy(alpha = 0.5f), RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.95f) {
                                val trimmed = pathInputText.trim()
                                if (trimmed.isNotEmpty()) {
                                    currentPath = trimmed
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Перейти",
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorMessage ?: "",
                        color = Color(0xFFDC4646),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = colors.border, thickness = 1.dp)
                Spacer(modifier = Modifier.height(6.dp))

                // Subdirectories list
                Text(
                    text = "ПАПКИ ВНУТРИ (${folderList.size}):",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp,
                    color = colors.textMuted
                )

                Spacer(modifier = Modifier.height(6.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 220.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.surfaceVariant.copy(alpha = 0.4f))
                        .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                ) {
                    if (folderList.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(140.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (errorMessage != null) "Нет доступа" else "Нет подпапок",
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().padding(4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            items(folderList) { sub ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .tactileClickable(pressedScale = 0.98f) {
                                            val separator = if (currentPath.endsWith("/")) "" else "/"
                                            currentPath = "$currentPath$separator$sub"
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = sub,
                                        color = colors.textPrimary,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // New folder inline creation
                if (showNewFolderInput) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.accent, RoundedCornerShape(5.dp))
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = newFolderName,
                                onValueChange = { newFolderName = it },
                                textStyle = TextStyle(
                                    color = colors.textPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                ),
                                cursorBrush = SolidColor(colors.accent),
                                singleLine = true,
                                decorationBox = { inner ->
                                    if (newFolderName.isEmpty()) {
                                        Text(
                                            text = "имя новой папки...",
                                            color = colors.textMuted,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    inner()
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.accent)
                                .tactileClickable(pressedScale = 0.95f) {
                                    val name = newFolderName.trim()
                                    if (name.isNotEmpty()) {
                                        val separator = if (currentPath.endsWith("/")) "" else "/"
                                        val newTarget = "$currentPath$separator$name"
                                        val dir = File(newTarget)
                                        try {
                                            val created = dir.exists() || dir.mkdirs()
                                            if (!created && dev.borich.agydroid.root.RootShellManager.detectRoot(false).isGranted) {
                                                dev.borich.agydroid.root.RootShellManager.execute("mkdir -p \"$newTarget\"")
                                            }
                                        } catch (_: Exception) {
                                            if (dev.borich.agydroid.root.RootShellManager.detectRoot(false).isGranted) {
                                                dev.borich.agydroid.root.RootShellManager.execute("mkdir -p \"$newTarget\"")
                                            }
                                        }
                                        showNewFolderInput = false
                                        newFolderName = ""
                                        currentPath = newTarget
                                    }
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Создать",
                                color = colors.onAccent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Bottom Action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Button to toggle create new folder
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.95f) {
                                showNewFolderInput = !showNewFolderInput
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = colors.textPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Папка",
                                color = colors.textPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                    }

                    // Main select button
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.accent)
                            .tactileClickable(pressedScale = 0.96f) {
                                onSelectWorkspace(currentPath)
                                onDismiss()
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "ВЫБРАТЬ ЭТОТ ПРОЕКТ",
                            color = colors.onAccent,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            letterSpacing = 0.4.sp
                        )
                    }
                }
            }
        }
    }
}
