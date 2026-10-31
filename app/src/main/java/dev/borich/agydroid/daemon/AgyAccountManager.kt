package dev.borich.agydroid.daemon

import android.net.Uri
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.model.GoogleAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

class AgyAccountManager {

    companion object {
        private const val TAG = "AgyAccountManager"
        const val BASE_DIR = "/data/local/tmp/agy_home/.gemini"
        const val ACCOUNTS_DIR = "$BASE_DIR/accounts"
        const val ACCOUNTS_JSON = "$BASE_DIR/google_accounts.json"
        const val ACTIVE_SECRET_PATH = "$BASE_DIR/secret.json"
        const val ACTIVE_OAUTH_PATH = "$BASE_DIR/oauth_creds.json"

        const val OAUTH_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        const val OAUTH_TOKEN_URL = "https://oauth2.googleapis.com/token"
        const val OAUTH_CLIENT_ID = "1071006060591-tmhssin2h21lcre235vtolojh4g403ep.apps.googleusercontent.com"
        const val OAUTH_CLIENT_SECRET = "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"
        const val OAUTH_REDIRECT_URI = "https://oauth2.googleapis.com/token"
        const val OAUTH_REDIRECT_URI_OOB = "urn:ietf:wg:oauth:2.0:oob"
        const val OAUTH_SCOPES = "https://www.googleapis.com/auth/userinfo.email https://www.googleapis.com/auth/cloud-platform https://www.googleapis.com/auth/cclog"

        fun buildOAuthUrl(redirectUri: String = OAUTH_REDIRECT_URI): String {
            return Uri.parse(OAUTH_AUTH_URL).buildUpon()
                .appendQueryParameter("client_id", OAUTH_CLIENT_ID)
                .appendQueryParameter("redirect_uri", redirectUri)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", OAUTH_SCOPES)
                .appendQueryParameter("access_type", "offline")
                .appendQueryParameter("prompt", "consent")
                .build()
                .toString()
        }

        fun extractAuthCode(input: String): String {
            val trimmed = input.trim()
            if (trimmed.contains("code=")) {
                val uri = try { Uri.parse(trimmed) } catch (e: Exception) { null }
                val codeParam = uri?.getQueryParameter("code")
                if (!codeParam.isNullOrBlank()) {
                    return codeParam
                }
                val match = Regex("""(?:^|[?&])code=([^&\s]+)""").find(trimmed)
                if (match != null) {
                    val raw = match.groupValues[1]
                    return try { URLDecoder.decode(raw, "UTF-8") } catch (e: Exception) { raw }
                }
            }
            return trimmed
        }
    }

    private val gson = Gson()
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    suspend fun getAccounts(): List<GoogleAccount> = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val accountsJsonStr = readRootFile(ACCOUNTS_JSON) ?: return@withContext emptyList()
            val jsonRoot = JsonParser.parseString(accountsJsonStr).asJsonObject

            val activeEmail = if (jsonRoot.has("active") && !jsonRoot.get("active").isJsonNull) {
                jsonRoot.get("active").asString
            } else null

            val resultList = mutableListOf<GoogleAccount>()
            val seenEmails = mutableSetOf<String>()

            // 1. Add active if present
            if (!activeEmail.isNullOrBlank()) {
                val hasCreds = hasCredentialsFor(activeEmail)
                resultList.add(
                    GoogleAccount(
                        email = activeEmail,
                        isActive = true,
                        hasCredentials = hasCreds,
                        geminiQuota = if (hasCreds) "100%" else "—",
                        nonGeminiQuota = if (hasCreds) "100%" else "—"
                    )
                )
                seenEmails.add(activeEmail)
            }

            // 2. Add from "accounts" array (new format) or "old" array (legacy format)
            val listField = when {
                jsonRoot.has("accounts") -> jsonRoot.getAsJsonArray("accounts")
                jsonRoot.has("old") -> jsonRoot.getAsJsonArray("old")
                else -> null
            }

            listField?.forEach { element ->
                val email = when {
                    element.isJsonObject -> element.asJsonObject.get("email")?.asString ?: ""
                    element.isJsonPrimitive -> element.asString
                    else -> ""
                }.trim()

                if (email.isNotEmpty() && !seenEmails.contains(email)) {
                    val hasCreds = hasCredentialsFor(email)
                    resultList.add(
                        GoogleAccount(
                            email = email,
                            isActive = false,
                            hasCredentials = hasCreds,
                            geminiQuota = if (hasCreds) "100%" else "—",
                            nonGeminiQuota = if (hasCreds) "100%" else "—"
                        )
                    )
                    seenEmails.add(email)
                }
            }

            // 3. Check for any account folders in ACCOUNTS_DIR
            val dirsOut = Shell.cmd("ls -1 $ACCOUNTS_DIR 2>/dev/null").exec().out
            for (dirName in dirsOut) {
                val email = dirName.trim()
                if (email.contains("@") && !seenEmails.contains(email)) {
                    val hasCreds = hasCredentialsFor(email)
                    resultList.add(
                        GoogleAccount(
                            email = email,
                            isActive = false,
                            hasCredentials = hasCreds,
                            geminiQuota = if (hasCreds) "100%" else "—",
                            nonGeminiQuota = if (hasCreds) "100%" else "—"
                        )
                    )
                    seenEmails.add(email)
                }
            }

            resultList
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load accounts", e)
            emptyList()
        }
    }

    suspend fun getActiveEmail(): String? = withContext(Dispatchers.IO) {
        try {
            val accountsJsonStr = readRootFile(ACCOUNTS_JSON) ?: return@withContext null
            val jsonRoot = JsonParser.parseString(accountsJsonStr).asJsonObject
            if (jsonRoot.has("active") && !jsonRoot.get("active").isJsonNull) {
                jsonRoot.get("active").asString
            } else null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get active email", e)
            null
        }
    }

    suspend fun getActiveTokens(): Pair<String?, String?> = withContext(Dispatchers.IO) {
        try {
            // Check ACTIVE_OAUTH_PATH first
            val oauthStr = readRootFile(ACTIVE_OAUTH_PATH)
            if (!oauthStr.isNullOrBlank()) {
                val json = JsonParser.parseString(oauthStr).asJsonObject
                val access = json.get("access_token")?.asString
                val refresh = json.get("refresh_token")?.asString
                if (!access.isNullOrBlank() || !refresh.isNullOrBlank()) {
                    return@withContext Pair(access, refresh)
                }
            }

            // Fallback to ACTIVE_SECRET_PATH
            val secretStr = readRootFile(ACTIVE_SECRET_PATH)
            if (!secretStr.isNullOrBlank()) {
                val json = JsonParser.parseString(secretStr).asJsonObject
                val tokenObj = if (json.has("token")) json.getAsJsonObject("token") else json
                val access = tokenObj.get("access_token")?.asString
                val refresh = tokenObj.get("refresh_token")?.asString
                return@withContext Pair(access, refresh)
            }
            Pair(null, null)
        } catch (e: Exception) {
            Log.e(TAG, "Error getting active tokens", e)
            Pair(null, null)
        }
    }

    suspend fun updateActiveAccessToken(newAccessToken: String): Unit = withContext(Dispatchers.IO) {
        try {
            val oauthStr = readRootFile(ACTIVE_OAUTH_PATH)
            if (!oauthStr.isNullOrBlank()) {
                val json = JsonParser.parseString(oauthStr).asJsonObject
                json.addProperty("access_token", newAccessToken)
                writeRootFile(ACTIVE_OAUTH_PATH, gson.toJson(json))
            }
            val activeEmail = getActiveEmail()
            if (!activeEmail.isNullOrBlank()) {
                val accOauth = "$ACCOUNTS_DIR/$activeEmail/oauth_creds.json"
                val accStr = readRootFile(accOauth)
                if (!accStr.isNullOrBlank()) {
                    val json = JsonParser.parseString(accStr).asJsonObject
                    json.addProperty("access_token", newAccessToken)
                    writeRootFile(accOauth, gson.toJson(json))
                }
            }
            Unit
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update active access token on disk", e)
        }
    }

    suspend fun switchAccount(email: String): Boolean = withContext(Dispatchers.IO) {
        Log.i(TAG, "Switching active Google account to: $email")
        try {
            ensureInitialized()
            val accountDir = "$ACCOUNTS_DIR/$email"

            // If account has saved secret, restore it to active paths
            val hasAccountSecret = Shell.cmd("test -f $accountDir/secret.json && echo YES || echo NO").exec().out.any { it.contains("YES") }
            if (hasAccountSecret) {
                Shell.cmd("cp -f $accountDir/secret.json $ACTIVE_SECRET_PATH").exec()
                Shell.cmd("chmod 600 $ACTIVE_SECRET_PATH").exec()
            }

            val hasAccountOauth = Shell.cmd("test -f $accountDir/oauth_creds.json && echo YES || echo NO").exec().out.any { it.contains("YES") }
            if (hasAccountOauth) {
                Shell.cmd("cp -f $accountDir/oauth_creds.json $ACTIVE_OAUTH_PATH").exec()
                Shell.cmd("chmod 600 $ACTIVE_OAUTH_PATH").exec()
            }

            // Update google_accounts.json
            updateAccountsFile(activeEmail = email)

            // Touch secret_daemon socket or notify if needed (daemon reads file per request)
            Log.i(TAG, "Account switched successfully to $email")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to switch account to $email", e)
            false
        }
    }

    suspend fun addAccount(
        targetEmail: String,
        credentialsInput: String?,
        setAsActive: Boolean = true
    ): Result<GoogleAccount> = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            var email = targetEmail.trim()
            var secretJsonContent: String? = null
            var oauthCredsContent: String? = null

            // If credentials JSON is provided, extract tokens & auto-discover email if needed
            if (!credentialsInput.isNullOrBlank()) {
                val inputTrimmed = credentialsInput.trim()
                if (!inputTrimmed.startsWith("{")) {
                    return@withContext exchangeOAuthCodeAndAddAccount(inputTrimmed, targetEmail, setAsActive)
                }

                try {
                    val parsed = JsonParser.parseString(inputTrimmed).asJsonObject
                    
                    // Case A: Full secret.json structure: {"token": {...}, "id_token_email": "..."}
                    if (parsed.has("token") && parsed.has("id_token_email")) {
                        if (email.isEmpty()) {
                            email = parsed.get("id_token_email").asString
                        }
                        secretJsonContent = inputTrimmed
                        val tokenObj = parsed.getAsJsonObject("token")
                        oauthCredsContent = gson.toJson(
                            mapOf(
                                "access_token" to tokenObj.get("access_token")?.asString,
                                "refresh_token" to tokenObj.get("refresh_token")?.asString,
                                "token_type" to (tokenObj.get("token_type")?.asString ?: "Bearer")
                            )
                        )
                    } 
                    // Case B: oauth_creds.json structure: {"access_token": "...", "refresh_token": "...", "id_token": "..."}
                    else if (parsed.has("refresh_token") || parsed.has("access_token")) {
                        val accessToken = parsed.get("access_token")?.asString ?: ""
                        val refreshToken = parsed.get("refresh_token")?.asString ?: ""
                        val idToken = parsed.get("id_token")?.asString

                        // Extract email from id_token JWT if email was not supplied
                        if (email.isEmpty() && !idToken.isNullOrBlank()) {
                            email = extractEmailFromJwt(idToken) ?: ""
                        }

                        // Fallback to userinfo if email is still empty
                        if (email.isEmpty() && accessToken.isNotEmpty()) {
                            email = fetchEmailFromUserInfo(accessToken) ?: ""
                        }

                        oauthCredsContent = inputTrimmed

                        val secretObj = JsonObject().apply {
                            val tokenObj = JsonObject().apply {
                                addProperty("access_token", accessToken)
                                addProperty("token_type", "Bearer")
                                addProperty("refresh_token", refreshToken)
                                addProperty("expires_in", if (parsed.has("expires_in")) parsed.get("expires_in").asInt else 3599)
                            }
                            add("token", tokenObj)
                            addProperty("auth_method", "consumer")
                            addProperty("id_token_email", email)
                        }
                        secretJsonContent = gson.toJson(secretObj)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not parse credentials input as JSON: ${e.message}")
                }
            }

            if (email.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Email address could not be determined"))
            }

            val accountDir = "$ACCOUNTS_DIR/$email"
            Shell.cmd("mkdir -p $accountDir").exec()

            // Save secret.json if constructed
            if (!secretJsonContent.isNullOrBlank()) {
                writeRootFile("$accountDir/secret.json", secretJsonContent)
            }
            // Save oauth_creds.json if constructed
            if (!oauthCredsContent.isNullOrBlank()) {
                writeRootFile("$accountDir/oauth_creds.json", oauthCredsContent)
            }

            val hasCreds = hasCredentialsFor(email)
            val newAccount = GoogleAccount(
                email = email,
                isActive = setAsActive,
                hasCredentials = hasCreds
            )

            // Update google_accounts.json
            updateAccountsFile(newEmailToAdd = email, activeEmail = if (setAsActive) email else null)

            if (setAsActive && hasCreds) {
                switchAccount(email)
            }

            Log.i(TAG, "Added Google account: $email (hasCreds=$hasCreds, active=$setAsActive)")
            Result.success(newAccount)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add account", e)
            Result.failure(e)
        }
    }

    suspend fun exchangeOAuthCodeAndAddAccount(
        authCodeOrToken: String,
        targetEmail: String? = null,
        setAsActive: Boolean = true
    ): Result<GoogleAccount> = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val input = authCodeOrToken.trim()
            if (input.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Auth code cannot be empty"))
            }

            // If input is already JSON token or secret
            if (input.startsWith("{")) {
                return@withContext addAccount(targetEmail ?: "", input, setAsActive)
            }

            val code = extractAuthCode(input)
            Log.d(TAG, "Exchanging OAuth authorization code...")

            // Attempt exchange with primary redirect_uri (https://oauth2.googleapis.com/token)
            var exchangeResult = performTokenExchange(code, OAUTH_REDIRECT_URI)
            if (exchangeResult.isFailure && exchangeResult.exceptionOrNull()?.message?.contains("redirect_uri", ignoreCase = true) == true) {
                Log.w(TAG, "Primary redirect_uri failed, trying OOB fallback...")
                exchangeResult = performTokenExchange(code, OAUTH_REDIRECT_URI_OOB)
            }

            val tokenJsonStr = exchangeResult.getOrThrow()
            val tokenJson = JsonParser.parseString(tokenJsonStr).asJsonObject

            val accessToken = tokenJson.get("access_token")?.asString
            val idToken = tokenJson.get("id_token")?.asString

            var resolvedEmail = targetEmail?.trim()?.ifBlank { null }
            if (resolvedEmail == null && !idToken.isNullOrBlank()) {
                resolvedEmail = extractEmailFromJwt(idToken)
            }
            if (resolvedEmail == null && !accessToken.isNullOrBlank()) {
                resolvedEmail = fetchEmailFromUserInfo(accessToken)
            }

            if (resolvedEmail.isNullOrBlank()) {
                return@withContext Result.failure(IllegalStateException("Failed to determine email from Google account response"))
            }

            addAccount(
                targetEmail = resolvedEmail,
                credentialsInput = tokenJsonStr,
                setAsActive = setAsActive
            )
        } catch (e: Exception) {
            Log.e(TAG, "OAuth exchange failed", e)
            Result.failure(e)
        }
    }

    private fun performTokenExchange(code: String, redirectUri: String): Result<String> {
        return try {
            val body = FormBody.Builder()
                .add("client_id", OAUTH_CLIENT_ID)
                .add("client_secret", OAUTH_CLIENT_SECRET)
                .add("code", code)
                .add("grant_type", "authorization_code")
                .add("redirect_uri", redirectUri)
                .build()

            val req = Request.Builder()
                .url(OAUTH_TOKEN_URL)
                .post(body)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string() ?: ""
                if (!resp.isSuccessful) {
                    val errorMsg = try {
                        val errJson = JsonParser.parseString(bodyStr).asJsonObject
                        errJson.get("error_description")?.asString
                            ?: errJson.get("error")?.asString
                            ?: "HTTP ${resp.code}"
                    } catch (e: Exception) {
                        "HTTP ${resp.code}: $bodyStr"
                    }
                    Result.failure(Exception(errorMsg))
                } else {
                    Result.success(bodyStr)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchEmailFromUserInfo(accessToken: String): String? {
        return try {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v2/userinfo")
                .addHeader("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bodyStr = resp.body?.string() ?: return null
                    val obj = JsonParser.parseString(bodyStr).asJsonObject
                    obj.get("email")?.asString
                } else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch userinfo", e)
            null
        }
    }

    suspend fun removeAccount(email: String): Boolean = withContext(Dispatchers.IO) {
        Log.i(TAG, "Removing Google account: $email")
        try {
            val accountDir = "$ACCOUNTS_DIR/$email"
            Shell.cmd("rm -rf $accountDir").exec()

            val currentAccounts = getAccounts().filter { it.email != email }
            val wasActive = getActiveEmail() == email
            val newActive = if (wasActive) currentAccounts.firstOrNull()?.email else getActiveEmail()

            updateAccountsFile(newActiveEmail = newActive, removedEmail = email)

            if (wasActive && newActive != null) {
                switchAccount(newActive)
            }

            Log.i(TAG, "Removed account: $email (new active: $newActive)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove account $email", e)
            false
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private fun ensureInitialized() {
        Shell.cmd("mkdir -p $ACCOUNTS_DIR").exec()

        // Check if accounts/ directory is empty, but we have active credentials
        val existingAccountsJson = readRootFile(ACCOUNTS_JSON)
        if (!existingAccountsJson.isNullOrBlank()) {
            try {
                val jsonRoot = JsonParser.parseString(existingAccountsJson).asJsonObject
                val active = if (jsonRoot.has("active") && !jsonRoot.get("active").isJsonNull) {
                    jsonRoot.get("active").asString
                } else null

                if (!active.isNullOrBlank()) {
                    val activeDir = "$ACCOUNTS_DIR/$active"
                    val activeDirExists = Shell.cmd("test -d $activeDir && echo YES || echo NO").exec().out.any { it.contains("YES") }
                    if (!activeDirExists) {
                        Shell.cmd("mkdir -p $activeDir").exec()
                        Shell.cmd("test -f $ACTIVE_SECRET_PATH && cp $ACTIVE_SECRET_PATH $activeDir/secret.json").exec()
                        Shell.cmd("test -f $ACTIVE_OAUTH_PATH && cp $ACTIVE_OAUTH_PATH $activeDir/oauth_creds.json").exec()
                        Log.i(TAG, "Migrated initial active credentials to $activeDir")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "ensureInitialized migration check failed", e)
            }
        }
    }

    private fun hasCredentialsFor(email: String): Boolean {
        val check = Shell.cmd("test -f $ACCOUNTS_DIR/$email/secret.json && echo YES || echo NO").exec()
        return check.out.any { it.contains("YES") }
    }

    private fun updateAccountsFile(
        activeEmail: String? = null,
        newEmailToAdd: String? = null,
        newActiveEmail: String? = null,
        removedEmail: String? = null
    ) {
        try {
            val existing = readRootFile(ACCOUNTS_JSON)
            val root = if (!existing.isNullOrBlank()) {
                try {
                    JsonParser.parseString(existing).asJsonObject
                } catch (e: Exception) {
                    JsonObject()
                }
            } else JsonObject()

            // Resolve active
            val currentActive = when {
                activeEmail != null -> activeEmail
                newActiveEmail != null -> newActiveEmail
                root.has("active") && !root.get("active").isJsonNull -> root.get("active").asString
                else -> null
            }

            if (currentActive != null) {
                root.addProperty("active", currentActive)
            } else {
                root.remove("active")
            }

            // Collect all accounts
            val accountsList = mutableListOf<String>()
            if (currentActive != null && currentActive != removedEmail) {
                accountsList.add(currentActive)
            }

            val existingArray = when {
                root.has("accounts") -> root.getAsJsonArray("accounts")
                root.has("old") -> root.getAsJsonArray("old")
                else -> null
            }
            existingArray?.forEach { el ->
                val str = when {
                    el.isJsonObject -> el.asJsonObject.get("email")?.asString ?: ""
                    el.isJsonPrimitive -> el.asString
                    else -> ""
                }
                if (str.isNotEmpty() && str != removedEmail && !accountsList.contains(str)) {
                    accountsList.add(str)
                }
            }

            if (newEmailToAdd != null && !accountsList.contains(newEmailToAdd)) {
                accountsList.add(newEmailToAdd)
            }

            val newAccountsArray = JsonArray()
            accountsList.forEach { newAccountsArray.add(it) }
            root.add("accounts", newAccountsArray)
            root.remove("old") // migrate to clean "accounts"

            writeRootFile(ACCOUNTS_JSON, gson.toJson(root))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update accounts json", e)
        }
    }

    private fun extractEmailFromJwt(jwt: String): String? {
        return try {
            val parts = jwt.split(".")
            if (parts.size >= 2) {
                val payloadJson = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
                val json = JsonParser.parseString(payloadJson).asJsonObject
                json.get("email")?.asString
            } else null
        } catch (e: Exception) {
            Log.w(TAG, "extractEmailFromJwt failed", e)
            null
        }
    }

    private fun readRootFile(path: String): String? {
        val res = Shell.cmd("cat $path 2>/dev/null").exec()
        return if (res.isSuccess && res.out.isNotEmpty()) {
            res.out.joinToString("\n")
        } else null
    }

    private fun writeRootFile(path: String, content: String): Boolean {
        // Safe multiline write using base64
        val b64 = Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP)
        val res = Shell.cmd("echo '$b64' | base64 -d > $path && chmod 600 $path").exec()
        return res.isSuccess
    }
}
