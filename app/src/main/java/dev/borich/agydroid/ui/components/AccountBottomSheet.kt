package dev.borich.agydroid.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.R
import dev.borich.agydroid.daemon.AgyAccountManager
import dev.borich.agydroid.model.GoogleAccount
import dev.borich.agydroid.ui.theme.GeminiPurple
import dev.borich.agydroid.ui.theme.LocalAppColors
import dev.borich.agydroid.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountBottomSheet(
    accounts: List<GoogleAccount>,
    activeEmail: String?,
    onDismiss: () -> Unit,
    onSwitchAccount: (String) -> Unit,
    onAddAccount: (email: String, credentialsJson: String?, setAsActive: Boolean) -> Unit,
    onRemoveAccount: (String) -> Unit,
    viewModel: ChatViewModel? = null,
    accountManager: AgyAccountManager = remember { AgyAccountManager() }
) {
    val colors = LocalAppColors.current
    var showAddDialog by remember { mutableStateOf(false) }
    var showManualInput by remember { mutableStateOf(false) }
    var authCodeInput by remember { mutableStateOf("") }
    var isExchangingCode by remember { mutableStateOf(false) }
    var isWaitingForBrowserLocal by remember { mutableStateOf(false) }
    var activeOAuthSession by remember { mutableStateOf<AgyAccountManager.OAuthSession?>(null) }
    var localErrorMessage by remember { mutableStateOf<String?>(null) }
    var inputEmail by remember { mutableStateOf("") }
    var inputJson by remember { mutableStateOf("") }
    var accountPendingDeletion by remember { mutableStateOf<GoogleAccount?>(null) }

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()

    val viewModelUiState = viewModel?.uiState?.collectAsState()?.value
    val isWaitingForBrowser = if (viewModel != null) {
        viewModelUiState?.isWaitingForOAuth == true
    } else {
        isWaitingForBrowserLocal
    }
    val displayedErrorMessage = (if (viewModel != null) viewModelUiState?.oauthErrorMessage else null) ?: localErrorMessage

    val startOAuth = {
        localErrorMessage = null
        val openBrowser = { url: String ->
            try {
                val customTabsIntent = androidx.browser.customtabs.CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build()
                customTabsIntent.launchUrl(context, Uri.parse(url))
                Toast.makeText(
                    context,
                    context.getString(R.string.oauth_toast_instruction),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    Toast.makeText(
                        context,
                        context.getString(R.string.oauth_toast_instruction),
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (e2: Exception) {
                    localErrorMessage = "Не удалось открыть браузер: ${e2.message}"
                }
            }
        }

        if (viewModel != null) {
            viewModel.startOAuthLogin(openBrowser)
        } else {
            coroutineScope.launch {
                try {
                    val session = accountManager.createLoopbackAuthSession()
                    activeOAuthSession = session
                    isWaitingForBrowserLocal = true
                    openBrowser(session.authUrl)
                    val result = session.waitForCompletion(setAsActive = true)
                    isWaitingForBrowserLocal = false
                    activeOAuthSession = null
                    result.onSuccess { account ->
                        onAddAccount(account.email, null, true)
                        showAddDialog = false
                        authCodeInput = ""
                        Toast.makeText(
                            context,
                            "Вход выполнен: ${account.email}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }.onFailure { err ->
                        if (err !is kotlinx.coroutines.CancellationException) {
                            localErrorMessage = err.message ?: "Ошибка авторизации Google"
                        }
                    }
                } catch (e: Exception) {
                    localErrorMessage = e.message
                    isWaitingForBrowserLocal = false
                }
            }
        }
    }

    val cancelOAuth = {
        if (viewModel != null) {
            viewModel.cancelOAuthLogin()
        } else {
            activeOAuthSession?.cancel()
            activeOAuthSession = null
            isWaitingForBrowserLocal = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.accounts_title),
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.accounts_subtitle),
                        color = colors.textMuted,
                        fontSize = 12.sp
                    )
                }

                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Add Account expandable form
            AnimatedVisibility(visible = showAddDialog) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.add_account_title),
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        IconButton(
                            onClick = {
                                cancelOAuth()
                                showAddDialog = false
                                authCodeInput = ""
                                localErrorMessage = null
                                showManualInput = false
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.close),
                                tint = colors.textMuted
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // 1. Google OAuth Button
                    Button(
                        onClick = { startOAuth() },
                        enabled = !isWaitingForBrowser && !isExchangingCode,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        ),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isWaitingForBrowser) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = colors.onAccent
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Ожидание авторизации в браузере...",
                                color = colors.onAccent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.OpenInBrowser,
                                contentDescription = null,
                                tint = colors.onAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.oauth_login_button),
                                color = colors.onAccent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (isWaitingForBrowser) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val currentAuthUrl = (if (viewModel != null) viewModel.activeOAuthSession?.authUrl else null)
                                ?: activeOAuthSession?.authUrl
                                ?: AgyAccountManager.buildOAuthUrl()

                            TextButton(
                                onClick = {
                                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(currentAuthUrl))
                                    Toast.makeText(context, "Ссылка авторизации скопирована", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text(
                                    text = "Скопировать ссылку",
                                    color = colors.accent,
                                    fontSize = 12.sp
                                )
                            }

                            TextButton(
                                onClick = { cancelOAuth() }
                            ) {
                                Text(
                                    text = stringResource(R.string.cancel),
                                    color = colors.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Если автоматический редирект не сработал, скопируйте URL перенаправления (или параметр code) из браузера и вставьте ниже:",
                        color = colors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // 2. Auth Code / URL / Token input field with paste button
                    OutlinedTextField(
                        value = authCodeInput,
                        onValueChange = {
                            authCodeInput = it
                            localErrorMessage = null
                        },
                        label = { Text("URL перенаправления или код (code)") },
                        placeholder = { Text("http://localhost:41487/oauth-callback?code=... или 4/0AY...") },
                        maxLines = 3,
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    val clip = clipboardManager.getText()?.text
                                    if (!clip.isNullOrBlank()) {
                                        authCodeInput = clip.trim()
                                        localErrorMessage = null
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentPaste,
                                    contentDescription = stringResource(R.string.oauth_paste_button),
                                    tint = colors.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (!displayedErrorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = displayedErrorMessage,
                            color = Color(0xFFFF5252),
                            fontSize = 12.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Action buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { showManualInput = !showManualInput }
                        ) {
                            Text(
                                text = stringResource(
                                    if (showManualInput) R.string.oauth_manual_toggle_hide
                                    else R.string.oauth_manual_toggle_show
                                ),
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                        }

                        Button(
                            onClick = {
                                if (authCodeInput.isNotBlank()) {
                                    isExchangingCode = true
                                    localErrorMessage = null
                                    if (viewModel != null) {
                                        viewModel.confirmManualOAuthCode(authCodeInput) {
                                            isExchangingCode = false
                                            authCodeInput = ""
                                            showAddDialog = false
                                            Toast.makeText(
                                                context,
                                                "Вход выполнен",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    } else {
                                        coroutineScope.launch {
                                            val redirect = activeOAuthSession?.redirectUri ?: AgyAccountManager.OAUTH_REDIRECT_URI
                                            val result = accountManager.exchangeOAuthCodeAndAddAccount(
                                                authCodeOrToken = authCodeInput,
                                                redirectUri = redirect,
                                                setAsActive = true
                                            )
                                            isExchangingCode = false
                                            result.onSuccess { account ->
                                                activeOAuthSession?.cancel()
                                                activeOAuthSession = null
                                                isWaitingForBrowserLocal = false
                                                onAddAccount(account.email, null, true)
                                                showAddDialog = false
                                                authCodeInput = ""
                                                Toast.makeText(
                                                    context,
                                                    "Вход выполнен: ${account.email}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }.onFailure { err ->
                                                localErrorMessage = err.message ?: "Ошибка авторизации Google"
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = authCodeInput.isNotBlank() && !isExchangingCode,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accent,
                                contentColor = colors.onAccent
                            ),
                            shape = RoundedCornerShape(5.dp)
                        ) {
                            if (isExchangingCode) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.onAccent
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = "Подтвердить",
                                color = colors.onAccent,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    // Collapsible manual JSON input section
                    AnimatedVisibility(visible = showManualInput) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(colors.border)
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            OutlinedTextField(
                                value = inputEmail,
                                onValueChange = { inputEmail = it },
                                label = { Text(stringResource(R.string.account_email_label)) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colors.accent,
                                    unfocusedBorderColor = colors.border,
                                    focusedTextColor = colors.textPrimary,
                                    unfocusedTextColor = colors.textPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            OutlinedTextField(
                                value = inputJson,
                                onValueChange = { inputJson = it },
                                label = { Text(stringResource(R.string.account_credentials_label)) },
                                placeholder = { Text(stringResource(R.string.account_credentials_placeholder)) },
                                maxLines = 4,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colors.accent,
                                    unfocusedBorderColor = colors.border,
                                    focusedTextColor = colors.textPrimary,
                                    unfocusedTextColor = colors.textPrimary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 72.dp)
                            )

                            Text(
                                text = stringResource(R.string.account_credentials_tip),
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Button(
                                    onClick = {
                                        if (inputEmail.isNotBlank() || inputJson.isNotBlank()) {
                                            onAddAccount(inputEmail, inputJson.ifBlank { null }, true)
                                            showAddDialog = false
                                            inputEmail = ""
                                            inputJson = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.surface),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.save_and_activate),
                                        color = colors.textPrimary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showAddDialog) {
                Spacer(modifier = Modifier.height(16.dp))
            }

            // Accounts List
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
            ) {
                if (accounts.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.no_accounts),
                            color = colors.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                }

                items(accounts) { account ->
                    val isActive = account.email == activeEmail || account.isActive
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isActive) colors.surfaceVariant else colors.surface)
                            .border(
                                width = 1.dp,
                                color = if (isActive) colors.accent else colors.border,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                if (!isActive) onSwitchAccount(account.email)
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = account.email,
                                    color = if (isActive) colors.accent else colors.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )

                                if (isActive) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(colors.accent.copy(alpha = 0.15f))
                                            .border(1.dp, colors.accent.copy(alpha = 0.5f), RoundedCornerShape(5.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.active),
                                            color = colors.accent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            // Quotas display
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(colors.surface)
                                        .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "Gemini: ${account.geminiQuota}",
                                        color = colors.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(colors.surface)
                                        .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "Non-Gemini: ${account.nonGeminiQuota}",
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // Remove / delete button with confirmation
                        IconButton(
                            onClick = { accountPendingDeletion = account },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = stringResource(R.string.remove_account),
                                tint = colors.textMuted.copy(alpha = 0.7f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Add Account Button
            if (!showAddDialog) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            showAddDialog = true
                            startOAuth()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        ),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInBrowser,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.oauth_login_button),
                            color = colors.onAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Button(
                        onClick = { showAddDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.surfaceVariant,
                            contentColor = colors.accent
                        ),
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    accountPendingDeletion?.let { account ->
        DeleteAccountConfirmationDialog(
            email = account.email,
            isActive = account.email.equals(activeEmail, ignoreCase = true),
            onConfirm = {
                val emailToRemove = account.email
                accountPendingDeletion = null
                onRemoveAccount(emailToRemove)
            },
            onDismiss = {
                accountPendingDeletion = null
            }
        )
    }
}
