package dev.borich.agydroid.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Info
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.R
import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.SearchMatchTier
import dev.borich.agydroid.model.SessionSearchResult
import dev.borich.agydroid.model.isModelSelected
import dev.borich.agydroid.model.modelSupportsEffort
import dev.borich.agydroid.service.AgyDaemonService
import dev.borich.agydroid.ui.camera.CameraCaptureScreen
import dev.borich.agydroid.ui.components.AccountBottomSheet
import dev.borich.agydroid.ui.components.AttachmentSourceSheet
import dev.borich.agydroid.ui.components.BufferPreviewDialog
import dev.borich.agydroid.ui.components.FilePathInputDialog
import dev.borich.agydroid.ui.components.EmptyChatState
import dev.borich.agydroid.ui.components.MessageCard
import dev.borich.agydroid.ui.components.PromptInputBar
import dev.borich.agydroid.ui.components.RewindConfirmationDialog
import dev.borich.agydroid.ui.components.SettingsSheet
import dev.borich.agydroid.ui.components.SuperswagAvatar
import dev.borich.agydroid.ui.components.UsageModalDialog
import dev.borich.agydroid.ui.components.ConfigModalDialog
import dev.borich.agydroid.ui.components.HelpModalDialog
import dev.borich.agydroid.ui.components.TasksModalDialog
import dev.borich.agydroid.ui.components.AskQuestionDialog
import dev.borich.agydroid.ui.components.GeminiEditorModalDialog
import dev.borich.agydroid.ui.components.ProjectPickerModalDialog
import dev.borich.agydroid.ui.components.formatShortModelName

import dev.borich.agydroid.ui.components.tactileClickable
import dev.borich.agydroid.ui.theme.AgyDroidTheme
import dev.borich.agydroid.ui.theme.DriftDanger
import dev.borich.agydroid.ui.theme.GeminiAmber
import dev.borich.agydroid.ui.theme.GeminiPurple
import dev.borich.agydroid.ui.theme.LocalAppColors
import dev.borich.agydroid.viewmodel.ChatViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }

        handleAuthRedirect(intent)

        // Start Foreground Service safely
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(Intent(this, AgyDaemonService::class.java))
            } else {
                startService(Intent(this, AgyDaemonService::class.java))
            }
        } catch (e: Exception) {
            android.util.Log.w("MainActivity", "Failed to start daemon service: ${e.message}")
        }

        setContent {
            val settings by viewModel.settings.collectAsState()
            AgyDroidTheme(
                appTheme = settings.theme,
                dynamicColor = settings.dynamicColor
            ) {
                MainScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthRedirect(intent)
    }

    private fun handleAuthRedirect(intent: Intent?) {
        val dataUri = intent?.data ?: return
        val uriStr = dataUri.toString()
        if (uriStr.contains("code=") || uriStr.contains("/oauth-callback")) {
            viewModel.confirmManualOAuthCode(uriStr) {
                Toast.makeText(this, "Вход выполнен через Google", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: ChatViewModel) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val uiState by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var showModelPicker by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showPathInputDialog by remember { mutableStateOf(false) }
    var showCameraScreen by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showGeminiEditorDialog by remember { mutableStateOf(false) }
    var geminiEditorInitialScope by remember { mutableStateOf(dev.borich.agydroid.settings.GeminiRulesManager.TargetScope.PROJECT) }
    var sessionToDelete by remember { mutableStateOf<AgentSession?>(null) }
    var promptInputText by remember { mutableStateOf("") }
    var rewindTargetMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var isBannerExpanded by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val sessionDateFormat = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }

    LaunchedEffect(drawerState.isOpen, drawerState.targetValue) {
        if (drawerState.isOpen || drawerState.targetValue == DrawerValue.Open) {
            keyboardController?.hide()
            focusManager.clearFocus()
        }
    }

    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    var storagePromptDismissed by remember { mutableStateOf(false) }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = dev.borich.agydroid.util.StorageAccessHelper.hasAllFilesAccess(context)
        viewModel.refreshStorageAccess(granted)
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.values.all { it } ||
                dev.borich.agydroid.util.StorageAccessHelper.hasAllFilesAccess(context)
        viewModel.refreshStorageAccess(granted)
    }

    LaunchedEffect(uiState.isRootCheckCompleted, uiState.isRootGranted, uiState.hasFileAccess) {
        if (uiState.isRootCheckCompleted && !uiState.isRootGranted) {
            val hasAccess = dev.borich.agydroid.util.StorageAccessHelper.hasAllFilesAccess(context)
            if (hasAccess) {
                viewModel.refreshStorageAccess(true)
                showStoragePermissionDialog = false
            } else if (!storagePromptDismissed) {
                showStoragePermissionDialog = true
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        viewModel.setNotifyOnCompletion(isGranted)
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        uris.forEach { uri ->
            viewModel.addAttachment(uri)
        }
    }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris: List<Uri> ->
        uris.forEach { uri ->
            viewModel.addAttachment(uri)
        }
    }

    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty() && uiState.targetScrollMessageId == null) {
            val total = listState.layoutInfo.totalItemsCount
            if (total > 0) {
                listState.scrollToItem(total - 1, Int.MAX_VALUE)
            }
        }
    }

    val lastContentLength = uiState.messages.lastOrNull()?.content?.length ?: 0
    LaunchedEffect(lastContentLength) {
        if (uiState.isStreaming && uiState.messages.isNotEmpty() && uiState.targetScrollMessageId == null) {
            val total = listState.layoutInfo.totalItemsCount
            if (total > 0) {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                if (lastVisible >= total - 2) {
                    listState.scrollToItem(total - 1, Int.MAX_VALUE)
                }
            }
        }
    }

    LaunchedEffect(uiState.targetScrollMessageId, uiState.messages) {
        val targetId = uiState.targetScrollMessageId ?: return@LaunchedEffect
        val targetIndex = uiState.messages.indexOfFirst { it.id == targetId }
        if (targetIndex >= 0) {
            listState.animateScrollToItem(targetIndex)
            viewModel.clearTargetScrollMessage()
        }
    }

    LaunchedEffect(uiState.highlightedMessageId) {
        if (uiState.highlightedMessageId != null) {
            kotlinx.coroutines.delay(2500)
            viewModel.clearHighlightedMessage()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = colors.bg,
                modifier = Modifier.width(300.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            SuperswagAvatar(modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.drawer_sessions_title),
                                color = colors.textPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                scope.launch { drawerState.close() }
                                showSettingsSheet = true
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.settings),
                                tint = colors.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))

                    // New Chat button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .tactileClickable(pressedScale = 0.97f) {
                                viewModel.createNewSession()
                                scope.launch { drawerState.close() }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.new_chat),
                            color = colors.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Marketplace button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .tactileClickable(pressedScale = 0.97f) {
                                scope.launch { drawerState.close() }
                                viewModel.showMarketplaceModal()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(5.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Extension,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Скиллы и плагины",
                            color = colors.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = "[шоп]",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = colors.accent
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Search field in Drift Shell RS R=8dp style
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .border(
                                width = 1.dp,
                                color = if (uiState.searchQuery.isNotEmpty()) colors.accent else colors.border,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = stringResource(R.string.search_sessions_hint),
                            tint = if (uiState.searchQuery.isNotEmpty()) colors.accent else colors.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        BasicTextField(
                            value = uiState.searchQuery,
                            onValueChange = { viewModel.onSearchQueryChange(it) },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Normal,
                                platformStyle = @Suppress("DEPRECATION") androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                    alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                    trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                                )
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier.weight(1f),
                            decorationBox = { innerTextField ->
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (uiState.searchQuery.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.search_sessions_hint),
                                            color = colors.textMuted,
                                            fontSize = 13.sp,
                                            lineHeight = 16.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(
                                                platformStyle = @Suppress("DEPRECATION") androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)
                                            )
                                        )
                                    }
                                    innerTextField()
                                }
                            }
                        )
                        if (uiState.searchQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .clickable { viewModel.clearSearch() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.search_clear),
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (uiState.searchQuery.isNotBlank()) {
                        if (uiState.isSearching) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.search_in_progress),
                                    color = colors.textMuted,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        } else if (uiState.searchResults.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.search_no_results),
                                    color = colors.textMuted,
                                    fontSize = 12.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        } else {
                            val titleResults = remember(uiState.searchResults) {
                                uiState.searchResults.filter { it.tier == SearchMatchTier.TITLE }
                            }
                            val userResults = remember(uiState.searchResults) {
                                uiState.searchResults.filter { it.tier == SearchMatchTier.USER }
                            }
                            val assistantResults = remember(uiState.searchResults) {
                                uiState.searchResults.filter { it.tier == SearchMatchTier.ASSISTANT }
                            }

                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (titleResults.isNotEmpty()) {
                                    item {
                                        SearchTierSectionHeader(
                                            title = stringResource(R.string.search_section_titles),
                                            count = titleResults.size
                                        )
                                    }
                                    items(titleResults) { result ->
                                        SearchResultCard(
                                            result = result,
                                            onClick = {
                                                viewModel.selectSearchResult(result) {
                                                    scope.launch { drawerState.close() }
                                                }
                                            }
                                        )
                                    }
                                }
                                if (userResults.isNotEmpty()) {
                                    item {
                                        SearchTierSectionHeader(
                                            title = stringResource(R.string.search_section_user),
                                            count = userResults.size
                                        )
                                    }
                                    items(userResults) { result ->
                                        SearchResultCard(
                                            result = result,
                                            onClick = {
                                                viewModel.selectSearchResult(result) {
                                                    scope.launch { drawerState.close() }
                                                }
                                            }
                                        )
                                    }
                                }
                                if (assistantResults.isNotEmpty()) {
                                    item {
                                        SearchTierSectionHeader(
                                            title = stringResource(R.string.search_section_assistant),
                                            count = assistantResults.size
                                        )
                                    }
                                    items(assistantResults) { result ->
                                        SearchResultCard(
                                            result = result,
                                            onClick = {
                                                viewModel.selectSearchResult(result) {
                                                    scope.launch { drawerState.close() }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // Persistent sessions list
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(uiState.sessions) { session ->
                                val isSelected = session.id == uiState.currentSessionId
                                val sessionTime = if (session.updatedAt > 0) session.updatedAt else session.createdAt
                                val dateFormatted = remember(sessionTime) { sessionDateFormat.format(Date(sessionTime)) }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) colors.surfaceVariant else colors.surface)
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) colors.accent else colors.border,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable {
                                            viewModel.switchSession(session.id)
                                            scope.launch { drawerState.close() }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = session.title,
                                            color = if (isSelected) colors.accent else colors.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = dateFormatted,
                                            color = colors.textMuted,
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1
                                        )
                                    }
                                    if (uiState.sessions.size > 1) {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(if (isSelected) colors.surface else colors.surfaceVariant)
                                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                                .clickable { sessionToDelete = session },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = stringResource(R.string.delete_session),
                                                tint = if (isSelected) colors.accent.copy(alpha = 0.85f) else colors.textMuted,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Account quick-switch in Drawer
                    val activeEmail = uiState.activeAccountEmail
                    val activeAccount = uiState.accounts.find { it.email == activeEmail || it.isActive }
                    val gemQuota = activeAccount?.geminiQuota ?: "100%"
                    val nonGemQuota = activeAccount?.nonGeminiQuota ?: "100%"

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .clickable {
                                scope.launch { drawerState.close() }
                                showAccountSheet = true
                            }
                            .padding(12.dp)
                    ) {
                        Text(
                            text = activeEmail ?: stringResource(R.string.no_account_selected),
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.surfaceVariant)
                                    .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.quota_gemini, gemQuota),
                                    color = colors.accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.surfaceVariant)
                                    .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.quota_non_gemini, nonGemQuota),
                                    color = colors.textMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = colors.bg,
            topBar = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.bg)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                    IconButton(onClick = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        scope.launch { drawerState.open() }
                    }) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = stringResource(R.string.menu),
                            tint = colors.textPrimary
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SuperswagAvatar(modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "agydroid",
                            color = colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        // Active Project Workspace Pill Badge in TopAppBar
                        val projectShape = RoundedCornerShape(5.dp)
                        val folderDisplayName = remember(uiState.currentWorkspacePath) {
                            val f = java.io.File(uiState.currentWorkspacePath)
                            if (uiState.currentWorkspacePath == "/" || f.name.isBlank()) "/" else f.name
                        }
                        Box(
                            modifier = Modifier
                                .clip(projectShape)
                                .background(colors.accent.copy(alpha = 0.12f))
                                .border(1.dp, colors.accent.copy(alpha = 0.45f), projectShape)
                                .tactileClickable(pressedScale = 0.92f) {
                                    viewModel.toggleProjectPickerModal(true)
                                }
                                .padding(horizontal = 7.dp, vertical = 2.5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(11.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = folderDisplayName,
                                    color = colors.accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 0.3.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Minimalist Drift-Shell-RS New Chat button in TopBar (R_SMALL = 5dp)
                    val newChatShape = RoundedCornerShape(5.dp)
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(newChatShape)
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, newChatShape)
                            .tactileClickable(pressedScale = 0.92f) {
                                viewModel.createNewSession()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.new_chat),
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
                    .windowInsetsPadding(
                        WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
                    )
            ) {
                // Auto-dismiss timers for banners (5 seconds) - pauses when expanded
                LaunchedEffect(uiState.accountBanner, isBannerExpanded) {
                    if (uiState.accountBanner != null && !isBannerExpanded) {
                        kotlinx.coroutines.delay(5000L)
                        viewModel.dismissAccountBanner()
                    }
                }
                LaunchedEffect(uiState.errorBanner, isBannerExpanded) {
                    if (uiState.errorBanner != null && !isBannerExpanded) {
                        kotlinx.coroutines.delay(5000L)
                        viewModel.dismissErrorBanner()
                    }
                }
                LaunchedEffect(uiState.accountBanner, uiState.errorBanner, uiState.patchingBanner) {
                    if (uiState.accountBanner == null && uiState.errorBanner == null && uiState.patchingBanner == null) {
                        isBannerExpanded = false
                    }
                }

                // Chat Messages List
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp)
                ) {
                    if (uiState.messages.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillParentMaxSize()
                                    .padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                EmptyChatState(
                                    currentWorkspacePath = uiState.currentWorkspacePath,
                                    onOpenProjectPicker = {
                                        viewModel.toggleProjectPickerModal(true)
                                    },
                                    onSelectHint = { hint ->
                                        promptInputText = hint
                                    }
                                )
                            }
                        }
                    }

                    items(
                        items = uiState.messages,
                        key = { it.id }
                    ) { message ->
                        val isHighlighted = message.id == uiState.highlightedMessageId
                        MessageCard(
                            message = message,
                            verbosity = settings.verbosity,
                            onToggleThinking = { viewModel.toggleThinkingCollapse(message.id) },
                            onClickBufferItem = { item -> viewModel.setPreviewBufferItem(item) },
                            onOpenBufferItemExternal = { item ->
                                try {
                                    val intent = viewModel.bufferManager.createViewIntent(item)
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                    Toast.makeText(context, context.getString(R.string.no_app_to_open_file), Toast.LENGTH_SHORT).show()
                                }
                            },
                            onShareBufferItem = { item ->
                                try {
                                    val intent = viewModel.bufferManager.createShareIntent(item)
                                    context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_file)))
                                } catch (e: Exception) {
                                    Toast.makeText(context, context.getString(R.string.failed_to_share, e.message ?: ""), Toast.LENGTH_SHORT).show()
                                }
                            },
                            onRequestRewind = { targetMsg ->
                                rewindTargetMessage = targetMsg
                            },
                            onEditPrompt = { text ->
                                promptInputText = text
                            },
                            onApproveTool = { tool -> viewModel.approveToolCall(tool.id) },
                            onRejectTool = { tool -> viewModel.rejectToolCall(tool.id) },
                            onQuoteText = { text ->
                                viewModel.addQuoteAttachment(text)
                                Toast.makeText(context, "Цитата прикреплена", Toast.LENGTH_SHORT).show()
                            },
                            modifier = if (isHighlighted) {
                                Modifier.border(1.5.dp, colors.accent, RoundedCornerShape(8.dp))
                            } else Modifier
                        )
                    }
                }

                // Dedicated Notification Banner plaque directly above the prompt input bar
                AnimatedVisibility(
                    visible = uiState.errorBanner != null || uiState.accountBanner != null || uiState.patchingBanner != null,
                    enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + slideInVertically(initialOffsetY = { it / 2 }),
                    exit = fadeOut(spring(stiffness = Spring.StiffnessMediumLow)) + slideOutVertically(targetOffsetY = { it / 2 })
                ) {
                    val isError = uiState.errorBanner != null
                    val isPatching = uiState.patchingBanner != null
                    val bannerText = uiState.errorBanner ?: uiState.patchingBanner ?: uiState.accountBanner ?: ""
                    val indicatorColor = if (isError) DriftDanger else if (isPatching) colors.accent else Color(0xFF10B981)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .animateContentSize()
                            .clickable { isBannerExpanded = !isBannerExpanded }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 4.dp)
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(indicatorColor)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bannerText,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        color = colors.textPrimary,
                                        maxLines = if (isBannerExpanded) Int.MAX_VALUE else 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (bannerText.length > 70 || bannerText.contains("\n")) {
                                        Text(
                                            text = if (isBannerExpanded) "[свернуть]" else "[развернуть...]",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            color = colors.accent,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(colors.surfaceVariant)
                                    .tactileClickable(pressedScale = 0.9f) {
                                        viewModel.dismissAccountBanner()
                                        viewModel.dismissErrorBanner()
                                        isBannerExpanded = false
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }

                // PromptInputBar with subagents in attachment menu
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp, top = 2.dp)
                ) {
                    PromptInputBar(
                        selectedModel = uiState.selectedModel,
                        selectedEffort = uiState.selectedEffort,
                        isStreaming = uiState.isStreaming,
                        pendingAttachments = uiState.pendingAttachments,
                        inputText = promptInputText,
                        inputHistory = uiState.inputHistory,
                        sessionId = uiState.currentSessionId ?: "",
                        activeSubagents = uiState.activeTasks.filter { it.isRunning },
                        onCancelSubagent = viewModel::cancelSubagent,
                        onInputTextChange = { promptInputText = it },
                        onFilesClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                        onGalleryClick = {
                            galleryPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onCameraClick = { showCameraScreen = true },
                        onEnterPathClick = { showPathInputDialog = true },
                        onRemoveAttachment = { item -> viewModel.removePendingAttachment(item) },
                        onClickAttachment = { item -> viewModel.setPreviewBufferItem(item) },
                        onSendMessage = { prompt, attachments ->
                            promptInputText = ""
                            viewModel.sendMessage(prompt, attachments)
                        },
                        onCancelStreaming = { viewModel.cancelActiveRun() },
                        onOpenModelSheet = {
                            showModelPicker = true
                            viewModel.refreshModelsIfStale()
                        },
                        onSlashCommand = { cmd ->
                            viewModel.executeSlashCommand(cmd)
                        },
                        focusRequester = focusRequester,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (showAccountSheet) {
            AccountBottomSheet(
                accounts = uiState.accounts,
                activeEmail = uiState.activeAccountEmail,
                onDismiss = { showAccountSheet = false },
                onSwitchAccount = { email ->
                    viewModel.switchAccount(email)
                    showAccountSheet = false
                },
                onAddAccount = { email, json, active ->
                    viewModel.addAccount(email, json, active)
                },
                onRemoveAccount = { email ->
                    viewModel.removeAccount(email)
                },
                viewModel = viewModel
            )
        }

        if (showStoragePermissionDialog) {
            AlertDialog(
                onDismissRequest = {
                    storagePromptDismissed = true
                    showStoragePermissionDialog = false
                },
                containerColor = colors.surface,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textSecondary,
                title = {
                    Text(
                        text = "Доступ к файлам",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = "Root-доступ не предоставлен. Разрешите доступ к файлам устройства, чтобы работать с проектами и документами без root."
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            storagePromptDismissed = true
                            showStoragePermissionDialog = false
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                try {
                                    allFilesAccessLauncher.launch(
                                        dev.borich.agydroid.util.StorageAccessHelper.createAllFilesAccessIntent(context)
                                    )
                                } catch (_: Exception) {
                                    try {
                                        allFilesAccessLauncher.launch(
                                            dev.borich.agydroid.util.StorageAccessHelper.createFallbackAllFilesAccessIntent()
                                        )
                                    } catch (_: Exception) {}
                                }
                            } else {
                                legacyStoragePermissionLauncher.launch(
                                    dev.borich.agydroid.util.StorageAccessHelper.getLegacyStoragePermissions()
                                )
                            }
                        }
                    ) {
                        Text("Разрешить", color = colors.accent, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            storagePromptDismissed = true
                            showStoragePermissionDialog = false
                        }
                    ) {
                        Text("Позже", color = colors.textMuted)
                    }
                }
            )
        }

        if (showModelPicker) {
            val currentModelOption = uiState.availableModels.find { isModelSelected(it.id, uiState.selectedModel) }
                ?: dev.borich.agydroid.daemon.AgyProcessManager.FALLBACK_MODELS.find { isModelSelected(it.id, uiState.selectedModel) }
            val supportsEffort = currentModelOption?.supportsEffort ?: modelSupportsEffort(uiState.selectedModel)

            ModalBottomSheet(
                onDismissRequest = { showModelPicker = false },
                sheetState = rememberModalBottomSheetState(),
                containerColor = colors.surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .navigationBarsPadding()
                ) {
                    Text(
                        text = stringResource(R.string.select_model_title),
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.select_model_subtitle),
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 14.dp)
                    )

                    // Agent Execution Mode Selector Card (Drift Shell RS 3-segment spring sliding pill, F5)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.agent_execution_mode),
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val activeModeColor = when (uiState.executionMode) {
                                ExecutionMode.AUTO -> colors.accent
                                ExecutionMode.PLAN -> GeminiPurple
                                ExecutionMode.ACCEPT_EDITS -> GeminiAmber
                            }
                            Text(
                                text = "${uiState.executionMode.label} (${uiState.executionMode.badgeText})",
                                color = activeModeColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Segmented 3-mode selector with continuous spring sliding pill indicator
                        val modeTargetIndex = when (uiState.executionMode) {
                            ExecutionMode.AUTO -> 0f
                            ExecutionMode.PLAN -> 1f
                            ExecutionMode.ACCEPT_EDITS -> 2f
                        }
                        val animatedModeIndex by animateFloatAsState(
                            targetValue = modeTargetIndex,
                            animationSpec = spring(
                                dampingRatio = 0.75f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "modeIndicatorOffset"
                        )

                        val slidingPillColor = when (uiState.executionMode) {
                            ExecutionMode.AUTO -> colors.accent
                            ExecutionMode.PLAN -> GeminiPurple
                            ExecutionMode.ACCEPT_EDITS -> GeminiAmber
                        }
                        val animatedPillColor by animateColorAsState(
                            targetValue = slidingPillColor,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "modePillColor"
                        )

                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .padding(3.dp)
                        ) {
                            val spacing = 4.dp
                            val segmentCount = 3
                            val segmentWidth = if (maxWidth > spacing * (segmentCount - 1)) {
                                (maxWidth - spacing * (segmentCount - 1)) / segmentCount
                            } else {
                                0.dp
                            }

                            // Continuous spring sliding pill indicator
                            Box(modifier = Modifier.matchParentSize()) {
                                Box(
                                    modifier = Modifier
                                        .offset(x = (segmentWidth + spacing) * animatedModeIndex)
                                        .width(segmentWidth)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(animatedPillColor)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing)
                            ) {
                                val modes = listOf(
                                    ExecutionMode.AUTO,
                                    ExecutionMode.PLAN,
                                    ExecutionMode.ACCEPT_EDITS
                                )
                                modes.forEach { mode ->
                                    val isSelected = mode == uiState.executionMode
                                    val animatedTextColor by animateColorAsState(
                                        targetValue = if (isSelected) colors.onAccent else colors.textMuted,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        ),
                                        label = "modeTextColor"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(4.dp))
                                            .tactileClickable(pressedScale = 0.96f) {
                                                viewModel.setExecutionMode(mode)
                                            }
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = mode.label,
                                            color = animatedTextColor,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Reasoning Effort Selector Card (Shown ONLY if model supports effort)
                    if (supportsEffort) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.reasoning_effort),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = when (uiState.selectedEffort) {
                                        EffortLevel.LOW -> stringResource(R.string.effort_low)
                                        EffortLevel.MEDIUM -> stringResource(R.string.effort_med)
                                        EffortLevel.HIGH -> stringResource(R.string.effort_high)
                                        EffortLevel.XHIGH -> "XHigh"
                                    },
                                    color = colors.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            val supportsXHigh = currentModelOption?.supportedEfforts?.contains("xhigh") == true
                            val effortLevels = buildList {
                                add(EffortLevel.LOW to stringResource(R.string.effort_low))
                                add(EffortLevel.MEDIUM to stringResource(R.string.effort_med))
                                add(EffortLevel.HIGH to stringResource(R.string.effort_high))
                                if (supportsXHigh) {
                                    add(EffortLevel.XHIGH to "XHigh")
                                }
                            }
                            val effortTargetIndex = effortLevels
                                .indexOfFirst { it.first == uiState.selectedEffort }
                                .let { if (it >= 0) it else (effortLevels.size - 1).coerceAtLeast(0) }
                                .toFloat()
                            val animatedEffortIndex by animateFloatAsState(
                                targetValue = effortTargetIndex,
                                animationSpec = spring(
                                    dampingRatio = 0.75f,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                label = "effortIndicatorOffset"
                            )

                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.surface)
                                    .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                    .padding(3.dp)
                            ) {
                                val spacing = 4.dp
                                val segmentCount = effortLevels.size
                                val segmentWidth = if (maxWidth > spacing * (segmentCount - 1)) {
                                    (maxWidth - spacing * (segmentCount - 1)) / segmentCount
                                } else {
                                    0.dp
                                }

                                // Continuous spring sliding pill indicator
                                Box(modifier = Modifier.matchParentSize()) {
                                    Box(
                                        modifier = Modifier
                                            .offset(x = (segmentWidth + spacing) * animatedEffortIndex)
                                            .width(segmentWidth)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(colors.accent)
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(spacing)
                                ) {
                                    effortLevels.forEach { (level, title) ->
                                        val isEffortSelected = level == uiState.selectedEffort
                                        val animatedTextColor by animateColorAsState(
                                            targetValue = if (isEffortSelected) colors.onAccent else colors.textMuted,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            ),
                                            label = "effortTextColor"
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(4.dp))
                                                .tactileClickable(pressedScale = 0.96f) {
                                                    viewModel.selectEffort(level)
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = title,
                                                color = animatedTextColor,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    Text(
                        text = stringResource(R.string.available_models),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(uiState.availableModels) { model ->
                            val isUnavailable = model.isUnavailable
                            val isSelected = !isUnavailable && isModelSelected(model.id, uiState.selectedModel)

                            val itemBgColor = when {
                                isUnavailable -> colors.surface.copy(alpha = 0.45f)
                                isSelected -> colors.surfaceVariant
                                else -> colors.surface
                            }
                            val itemBorderColor = when {
                                isUnavailable -> colors.border.copy(alpha = 0.25f)
                                isSelected -> colors.accent
                                else -> colors.border
                            }
                            val titleColor = when {
                                isUnavailable -> colors.textMuted.copy(alpha = 0.45f)
                                isSelected -> colors.accent
                                else -> colors.textPrimary
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(itemBgColor)
                                    .border(
                                        width = 1.dp,
                                        color = itemBorderColor,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .then(
                                        if (!isUnavailable) {
                                            Modifier.clickable {
                                                viewModel.selectModel(model.id)
                                                showModelPicker = false
                                            }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = model.displayName,
                                            color = titleColor,
                                            fontSize = 14.5.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                        )

                                        if (isUnavailable) {
                                            Spacer(modifier = Modifier.width(7.dp))
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(colors.surfaceVariant.copy(alpha = 0.4f))
                                                    .border(0.5.dp, colors.border.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Text(
                                                        text = "Unavailable",
                                                        color = colors.textMuted.copy(alpha = 0.5f),
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Icon(
                                                        imageVector = Icons.Outlined.Info,
                                                        contentDescription = null,
                                                        tint = colors.textMuted.copy(alpha = 0.5f),
                                                        modifier = Modifier.size(11.dp)
                                                    )
                                                }
                                            }
                                        } else if (model.isNotice) {
                                            Spacer(modifier = Modifier.width(7.dp))
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(colors.surfaceVariant.copy(alpha = 0.7f))
                                                    .border(0.5.dp, colors.border.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Text(
                                                        text = "Notice",
                                                        color = colors.textMuted,
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Icon(
                                                        imageVector = Icons.Outlined.Info,
                                                        contentDescription = null,
                                                        tint = colors.textMuted,
                                                        modifier = Modifier.size(11.dp)
                                                    )
                                                }
                                            }
                                        } else if (model.supportsEffort) {
                                            Spacer(modifier = Modifier.width(7.dp))
                                            val effortBadge = when (uiState.selectedEffort) {
                                                EffortLevel.LOW -> "Low"
                                                EffortLevel.MEDIUM -> "Medium"
                                                EffortLevel.HIGH -> "High"
                                                EffortLevel.XHIGH -> if (model.supportedEfforts.contains("xhigh")) "XHigh" else "High"
                                            }
                                            Text(
                                                text = effortBadge,
                                                color = if (isSelected) colors.accent else colors.textMuted,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (isSelected && model.supportsEffort) uiState.selectedModel else model.id,
                                        color = if (isUnavailable) colors.textMuted.copy(alpha = 0.35f) else colors.textMuted,
                                        fontSize = 11.5.sp
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showPathInputDialog) {
            FilePathInputDialog(
                bufferManager = viewModel.bufferManager,
                onDismiss = { showPathInputDialog = false },
                onConfirm = { path ->
                    viewModel.addPathAttachment(path)
                    showPathInputDialog = false
                }
            )
        }

        if (showCameraScreen) {
            CameraCaptureScreen(
                onDismiss = { showCameraScreen = false },
                onPhotoAccepted = { bitmap ->
                    viewModel.addBitmapAttachment(bitmap)
                    showCameraScreen = false
                }
            )
        }

        uiState.previewBufferItem?.let { item ->
            BufferPreviewDialog(
                item = item,
                bufferManager = viewModel.bufferManager,
                onDismiss = { viewModel.setPreviewBufferItem(null) },
                onOpenExternal = { target ->
                    try {
                        val intent = viewModel.bufferManager.createViewIntent(target)
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        Toast.makeText(context, context.getString(R.string.no_app_to_open_file), Toast.LENGTH_SHORT).show()
                    }
                },
                onShare = { target ->
                    try {
                        val intent = viewModel.bufferManager.createShareIntent(target)
                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_file)))
                    } catch (e: Exception) {
                        Toast.makeText(context, context.getString(R.string.failed_to_share, e.message ?: ""), Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        if (showSettingsSheet) {
            SettingsSheet(
                settings = settings,
                currentWorkspace = uiState.currentWorkspacePath,
                onOpenGeminiEditor = {
                    showSettingsSheet = false
                    geminiEditorInitialScope = dev.borich.agydroid.settings.GeminiRulesManager.TargetScope.PROJECT
                    showGeminiEditorDialog = true
                },
                onOpenGeminiEditorWithScope = { scope ->
                    showSettingsSheet = false
                    geminiEditorInitialScope = scope
                    showGeminiEditorDialog = true
                },
                onOpenMarketplace = {
                    showSettingsSheet = false
                    viewModel.showMarketplaceModal()
                },
                onThemeChange = { viewModel.setTheme(it) },
                onDynamicColorChange = { viewModel.setDynamicColor(it) },
                onLanguageChange = { viewModel.setLanguage(it) },
                onNotifyOnCompletionChange = { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        if (ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.setNotifyOnCompletion(true)
                        }
                    } else {
                        viewModel.setNotifyOnCompletion(enabled)
                    }
                },
                onDismiss = { showSettingsSheet = false }
            )
        }

        if (showGeminiEditorDialog || uiState.showGeminiEditorModal) {
            val initialScope = if (uiState.showGeminiEditorModal) {
                uiState.geminiEditorInitialScope
            } else {
                geminiEditorInitialScope
            }
            GeminiEditorModalDialog(
                currentWorkspace = uiState.currentWorkspacePath,
                initialScope = initialScope,
                onDismiss = {
                    showGeminiEditorDialog = false
                    viewModel.dismissGeminiEditorModal()
                }
            )
        }

        if (uiState.showMarketplaceModal) {
            val marketplaceViewModel: dev.borich.agydroid.ui.marketplace.MarketplaceViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
                factory = dev.borich.agydroid.ui.marketplace.MarketplaceViewModel.Factory(
                    application = context.applicationContext as android.app.Application
                )
            )
            androidx.compose.ui.window.Dialog(
                onDismissRequest = {
                    viewModel.dismissMarketplaceModal()
                },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false
                )
            ) {
                dev.borich.agydroid.ui.marketplace.MarketplaceScreen(
                    viewModel = marketplaceViewModel,
                    onBack = {
                        viewModel.dismissMarketplaceModal()
                    }
                )
            }
        }

        sessionToDelete?.let { session ->
            AlertDialog(
                onDismissRequest = { sessionToDelete = null },
                modifier = Modifier.border(1.dp, colors.border, RoundedCornerShape(12.dp)),
                containerColor = colors.surface,
                title = {
                    Text(
                        text = stringResource(R.string.delete_dialog_title),
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.delete_dialog_message),
                        color = colors.textMuted,
                        fontSize = 13.5.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.deleteSession(session.id)
                            sessionToDelete = null
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DriftDanger,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.delete_dialog_confirm),
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { sessionToDelete = null },
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.cancel),
                            color = colors.textMuted,
                            fontSize = 13.sp
                        )
                    }
                },
                shape = RoundedCornerShape(12.dp)
            )
        }

        rewindTargetMessage?.let { targetMsg ->
            RewindConfirmationDialog(
                message = targetMsg,
                onConfirm = {
                    rewindTargetMessage = null
                    val restoredText = viewModel.rewindToMessage(targetMsg.id)
                    if (restoredText != null) {
                        promptInputText = restoredText
                    }
                    scope.launch {
                        kotlinx.coroutines.delay(100)
                        focusRequester.requestFocus()
                        keyboardController?.show()
                    }
                },
                onDismiss = {
                    rewindTargetMessage = null
                }
            )
        }


        if (uiState.showUsageModal) {
            val activeAccount = uiState.accounts.find { it.email == uiState.activeAccountEmail || it.isActive }
            UsageModalDialog(
                account = activeAccount,
                tokenAccounting = uiState.tokenAccounting,
                turnCount = uiState.sessionTurns,
                messageCount = uiState.messages.size,
                activeModel = formatShortModelName(uiState.selectedModel),
                onDismiss = { viewModel.dismissUsageModal() },
                onCompactClick = { viewModel.compactCurrentSession() },
                onRefreshQuota = { viewModel.refreshAccounts() }
            )
        }

        if (uiState.showConfigModal) {
            ConfigModalDialog(
                currentMode = uiState.executionMode,
                currentEffort = uiState.selectedEffort,
                selectedModel = formatShortModelName(uiState.selectedModel),
                settings = settings,
                mcpToolsCount = uiState.mcpToolsCount,
                onSelectMode = { viewModel.setExecutionMode(it) },
                onSelectEffort = { viewModel.selectEffort(it) },
                onSelectVerbosity = { viewModel.setVerbosity(it) },
                onToggleAllowNonWorkspace = { viewModel.setAllowNonWorkspaceAccess(!settings.allowNonWorkspaceAccess) },
                onToggleSandbox = { viewModel.setEnableTerminalSandbox(!settings.enableTerminalSandbox) },
                onToggleG1Credits = { viewModel.setUseG1Credits(!settings.useG1Credits) },
                onToggleNotifications = { viewModel.setNotifyOnCompletion(!settings.notifyOnCompletion) },
                onSelectToolPermission = { viewModel.setToolPermission(it) },
                onSelectQueuedMessages = { viewModel.setQueuedMessages(it) },
                onSelectPickerGrouping = { viewModel.setPickerGrouping(it) },
                onOpenGeminiEditor = {
                    viewModel.dismissConfigModal()
                    showGeminiEditorDialog = true
                },
                onDismiss = { viewModel.dismissConfigModal() }
            )
        }

        if (uiState.showHelpModal) {
            HelpModalDialog(
                onSelectCommand = { cmd ->
                    promptInputText = "${cmd.command} "
                    focusRequester.requestFocus()
                },
                onDismiss = { viewModel.dismissHelpModal() }
            )
        }

        if (uiState.showTasksModal) {
            TasksModalDialog(
                tasks = uiState.activeTasks,
                isAgentBusy = uiState.isStreaming,
                onRefresh = { viewModel.refreshTasks() },
                onDismiss = { viewModel.dismissTasksModal() },
                onCancelTask = { taskId -> viewModel.cancelSubagent(taskId) }
            )
        }

        if (uiState.showProjectPickerModal) {
            ProjectPickerModalDialog(
                initialPath = uiState.currentWorkspacePath,
                recentPaths = settings.recentWorkspaces,
                onDismiss = { viewModel.toggleProjectPickerModal(false) },
                onSelectWorkspace = { newPath ->
                    viewModel.setWorkspacePath(newPath)
                    viewModel.toggleProjectPickerModal(false)
                }
            )
        }

        uiState.pendingQuestion?.let { qData ->
            AskQuestionDialog(
                questionData = qData,
                onConfirm = { answers -> viewModel.submitQuestionAnswer(answers) },
                onDismiss = { viewModel.dismissQuestionDialog() }
            )
        }
    }
}


@Composable
fun SearchTierSectionHeader(title: String, count: Int) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp, start = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title.lowercase(),
            color = colors.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(3.dp))
                .background(colors.surfaceVariant)
                .padding(horizontal = 4.dp, vertical = 1.dp)
        ) {
            Text(
                text = count.toString(),
                color = colors.textMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
fun SearchResultCard(
    result: SessionSearchResult,
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    val (badgeBg, badgeColor, badgeTextRes) = when (result.tier) {
        SearchMatchTier.TITLE -> Triple(
            colors.accent.copy(alpha = 0.18f),
            colors.accent,
            R.string.search_tier_title
        )
        SearchMatchTier.USER -> Triple(
            colors.surfaceVariant,
            colors.textPrimary,
            R.string.search_tier_user
        )
        SearchMatchTier.ASSISTANT -> Triple(
            colors.surfaceVariant,
            colors.textMuted,
            R.string.search_tier_assistant
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(badgeBg)
                    .border(0.5.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = stringResource(badgeTextRes),
                    color = badgeColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = result.sessionTitle,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        val annotatedSnippet = remember(result.snippet, result.matchStart, result.matchEnd, colors.accent) {
            buildAnnotatedString {
                val text = result.snippet
                val s = result.matchStart
                val e = result.matchEnd
                if (s in 0 until text.length && e in (s + 1)..text.length) {
                    append(text.substring(0, s))
                    withStyle(
                        style = SpanStyle(
                            color = colors.accent,
                            fontWeight = FontWeight.Bold,
                            background = colors.accent.copy(alpha = 0.18f)
                        )
                    ) {
                        append(text.substring(s, e))
                    }
                    if (e < text.length) {
                        append(text.substring(e))
                    }
                } else {
                    append(text)
                }
            }
        }
        Text(
            text = annotatedSnippet,
            color = colors.textMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
