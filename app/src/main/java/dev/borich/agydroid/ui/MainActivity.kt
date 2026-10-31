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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.R
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.service.AgyDaemonService
import dev.borich.agydroid.ui.camera.CameraCaptureScreen
import dev.borich.agydroid.ui.components.AccountBottomSheet
import dev.borich.agydroid.ui.components.AttachmentSourceSheet
import dev.borich.agydroid.ui.components.BufferPreviewDialog
import dev.borich.agydroid.ui.components.MessageCard
import dev.borich.agydroid.ui.components.PromptInputBar
import dev.borich.agydroid.ui.components.SettingsSheet
import dev.borich.agydroid.ui.components.SuperswagAvatar
import dev.borich.agydroid.ui.theme.AgyDroidTheme
import dev.borich.agydroid.ui.theme.BgDark
import dev.borich.agydroid.ui.theme.BorderDark
import dev.borich.agydroid.ui.theme.GeminiBlue
import dev.borich.agydroid.ui.theme.GeminiCyan
import dev.borich.agydroid.ui.theme.GeminiPurple
import dev.borich.agydroid.ui.theme.SurfaceDark
import dev.borich.agydroid.ui.theme.SurfaceVariantDark
import dev.borich.agydroid.ui.theme.TextMuted
import dev.borich.agydroid.ui.theme.TextPrimary
import dev.borich.agydroid.ui.theme.TextSecondary
import dev.borich.agydroid.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        // Start Foreground Service
        startService(Intent(this, AgyDaemonService::class.java))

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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: ChatViewModel) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var showModelPicker by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var showCameraScreen by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var promptInputText by remember { mutableStateOf("") }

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

    LaunchedEffect(uiState.messages.size, uiState.messages.lastOrNull()?.content?.length) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.size - 1)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = BgDark,
                modifier = Modifier.width(300.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .statusBarsPadding()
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
                                color = TextPrimary,
                                fontSize = 18.sp,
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
                                tint = TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))

                    // New Chat button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SurfaceVariantDark)
                            .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                            .clickable {
                                viewModel.createNewSession()
                                scope.launch { drawerState.close() }
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = GeminiCyan)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.new_chat),
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Persistent sessions list
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(uiState.sessions) { session ->
                            val isSelected = session.id == uiState.currentSessionId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) SurfaceVariantDark else Color.Transparent)
                                    .border(
                                        width = if (isSelected) 1.dp else 0.dp,
                                        color = if (isSelected) BorderDark else Color.Transparent,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        viewModel.switchSession(session.id)
                                        scope.launch { drawerState.close() }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = session.title,
                                        color = if (isSelected) GeminiCyan else TextPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = session.model.replace("gemini-", "").replace("-", " "),
                                        color = TextMuted,
                                        fontSize = 10.sp
                                    )
                                }
                                if (uiState.sessions.size > 1) {
                                    IconButton(
                                        onClick = { viewModel.deleteSession(session.id) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = stringResource(R.string.delete_session),
                                            tint = TextMuted,
                                            modifier = Modifier.size(16.dp)
                                        )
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
                            .background(SurfaceVariantDark)
                            .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                            .clickable {
                                scope.launch { drawerState.close() }
                                showAccountSheet = true
                            }
                            .padding(12.dp)
                    ) {
                        Text(
                            text = activeEmail ?: stringResource(R.string.no_account_selected),
                            color = TextPrimary,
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
                                    .background(Color(0xFF0F172A))
                                    .border(1.dp, GeminiCyan.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.quota_gemini, gemQuota),
                                    color = GeminiCyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xFF1E1035))
                                    .border(1.dp, GeminiPurple.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.quota_non_gemini, nonGemQuota),
                                    color = GeminiPurple,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Engine info in drawer footer
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SurfaceDark)
                            .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.engine_version, uiState.binaryVersion),
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            containerColor = BgDark,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = stringResource(R.string.menu),
                            tint = TextPrimary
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
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Round New Chat button in TopBar
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(SurfaceVariantDark)
                            .border(1.dp, BorderDark, CircleShape)
                            .clickable {
                                viewModel.createNewSession()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.new_chat),
                            tint = GeminiCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .imePadding()
            ) {
                // Auto-patching progress banner
                AnimatedVisibility(visible = uiState.patchingBanner != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GeminiPurple)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = uiState.patchingBanner ?: "",
                            color = Color.White,
                            fontSize = 12.sp
                        )
                    }
                }

                // Account switch confirmation banner
                AnimatedVisibility(visible = uiState.accountBanner != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF059669))
                            .clickable { viewModel.dismissAccountBanner() }
                            .padding(8.dp)
                    ) {
                        Text(
                            text = uiState.accountBanner ?: "",
                            color = Color.White,
                            fontSize = 12.sp
                        )
                    }
                }

                // Error banner if any
                AnimatedVisibility(visible = uiState.errorBanner != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFEF4444))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = uiState.errorBanner ?: "",
                            color = Color.White,
                            fontSize = 12.sp
                        )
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
                                    .fillMaxWidth()
                                    .height(260.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "agydroid",
                                    color = TextPrimary,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    items(uiState.messages) { message ->
                        MessageCard(
                            message = message,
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
                            onEditPrompt = { text ->
                                promptInputText = text
                            }
                        )
                    }
                }

                // Bottom bar with Buffer attachment and Model selector
                PromptInputBar(
                    selectedModel = uiState.selectedModel,
                    selectedEffort = uiState.selectedEffort,
                    isStreaming = uiState.isStreaming,
                    pendingAttachments = uiState.pendingAttachments,
                    inputText = promptInputText,
                    onInputTextChange = { promptInputText = it },
                    onAttachClick = { showAttachmentSheet = true },
                    onRemoveAttachment = { item -> viewModel.removePendingAttachment(item) },
                    onClickAttachment = { item -> viewModel.setPreviewBufferItem(item) },
                    onSendMessage = { prompt, attachments ->
                        viewModel.sendMessage(prompt, attachments)
                        promptInputText = ""
                    },
                    onCancelStreaming = { viewModel.cancelActiveRun() },
                    onOpenModelSheet = { showModelPicker = true },
                    modifier = Modifier.padding(12.dp)
                )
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
                }
            )
        }

        if (showModelPicker) {
            val currentModelOption = uiState.availableModels.find { it.id == uiState.selectedModel }
                ?: dev.borich.agydroid.daemon.AgyProcessManager.FALLBACK_MODELS.find { it.id == uiState.selectedModel }
            val supportsEffort = currentModelOption?.supportsEffort ?: uiState.selectedModel.contains("3.8")

            ModalBottomSheet(
                onDismissRequest = { showModelPicker = false },
                sheetState = rememberModalBottomSheetState(),
                containerColor = SurfaceDark
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .navigationBarsPadding()
                ) {
                    Text(
                        text = stringResource(R.string.select_model_title),
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.select_model_subtitle),
                        color = TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 14.dp)
                    )

                    // Reasoning Effort Selector Card (Shown ONLY if model supports effort)
                    if (supportsEffort) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceVariantDark)
                                .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.reasoning_effort),
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = when (uiState.selectedEffort) {
                                        EffortLevel.LOW -> stringResource(R.string.effort_low)
                                        EffortLevel.MEDIUM -> stringResource(R.string.effort_med)
                                        EffortLevel.HIGH -> stringResource(R.string.effort_high)
                                    },
                                    color = GeminiCyan,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            // Segmented 3-level selector matching Drift Shell RS tabs
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(SurfaceDark)
                                    .border(1.dp, BorderDark, RoundedCornerShape(5.dp))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val effortLevels = listOf(
                                    EffortLevel.LOW to stringResource(R.string.effort_low),
                                    EffortLevel.MEDIUM to stringResource(R.string.effort_med),
                                    EffortLevel.HIGH to stringResource(R.string.effort_high)
                                )
                                effortLevels.forEach { (level, title) ->
                                    val isEffortSelected = level == uiState.selectedEffort
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (isEffortSelected) GeminiCyan else Color.Transparent)
                                            .clickable { viewModel.selectEffort(level) }
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = title,
                                            color = if (isEffortSelected) Color(0xFF0A0B0E) else TextMuted,
                                            fontSize = 12.sp,
                                            fontWeight = if (isEffortSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    Text(
                        text = stringResource(R.string.available_models),
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(uiState.availableModels) { model ->
                            val isSelected = model.id == uiState.selectedModel
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) SurfaceVariantDark else SurfaceDark)
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) GeminiCyan else BorderDark,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        viewModel.selectModel(model.id)
                                        showModelPicker = false
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = model.displayName,
                                            color = if (isSelected) GeminiCyan else TextPrimary,
                                            fontSize = 14.5.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                        if (model.supportsEffort) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(GeminiCyan.copy(alpha = 0.15f))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                                            ) {
                                                Text(
                                                    text = "effort",
                                                    color = GeminiCyan,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = model.id,
                                        color = TextMuted,
                                        fontSize = 11.5.sp
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = GeminiCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showAttachmentSheet) {
            AttachmentSourceSheet(
                onDismiss = { showAttachmentSheet = false },
                onCameraClick = { showCameraScreen = true },
                onGalleryClick = {
                    galleryPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                },
                onFilesClick = {
                    filePickerLauncher.launch(arrayOf("*/*"))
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
    }
}
