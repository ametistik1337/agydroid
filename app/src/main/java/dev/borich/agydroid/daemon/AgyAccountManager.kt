package dev.borich.agydroid.daemon

import android.net.Uri
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.model.GoogleAccount
import dev.borich.agydroid.model.QuotaDetails
import dev.borich.agydroid.root.RootShellManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class AgyAccountManager {

    companion object {
        private const val TAG = "AgyAccountManager"
        const val BASE_DIR = "/data/local/tmp/agy_home/.gemini"
        const val ACCOUNTS_DIR = "$BASE_DIR/accounts"
        const val ACCOUNTS_JSON = "$BASE_DIR/google_accounts.json"
        const val ACTIVE_SECRET_PATH = "$BASE_DIR/secret.json"
        const val ACTIVE_OAUTH_PATH = "$BASE_DIR/oauth_creds.json"
        const val QUOTAS_CACHE_FILE = "$BASE_DIR/account_quotas.json"
        const val HOST_OAUTH_PATH = "/agents/.gemini/oauth_creds.json"
        const val HOST_ACCOUNTS_PATH = "/agents/.gemini/google_accounts.json"
        const val FALLBACK_HOST_OAUTH_PATH = "/sdcard/.gemini/oauth_creds.json"
        const val FALLBACK_HOST_ACCOUNTS_PATH = "/sdcard/.gemini/google_accounts.json"

        const val OAUTH_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        const val OAUTH_TOKEN_URL = "https://oauth2.googleapis.com/token"

        // Official Antigravity Client ID & Secret
        const val OAUTH_CLIENT_ID = "884354919052-36trc1jjb3tguiac32ov6cod268c5blh.apps.googleusercontent.com"
        const val OAUTH_CLIENT_SECRET = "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"

        // Backup Cloud Code Desktop Client ID & Secret
        const val BACKUP_OAUTH_CLIENT_ID = "1071006060591-tmhssin2h21lcre235vtolojh4g403ep.apps.googleusercontent.com"
        const val BACKUP_OAUTH_CLIENT_SECRET = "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"

        const val DEFAULT_OAUTH_PORT = 41487
        const val OAUTH_CALLBACK_PATH = "/oauth-callback"
        const val OAUTH_REDIRECT_URI = "http://localhost:$DEFAULT_OAUTH_PORT$OAUTH_CALLBACK_PATH"
        const val OAUTH_REDIRECT_URI_OOB = "urn:ietf:wg:oauth:2.0:oob"
        const val OAUTH_SCOPES = "https://www.googleapis.com/auth/userinfo.email https://www.googleapis.com/auth/cloud-platform https://www.googleapis.com/auth/cclog"

        private const val DRIFT_AUTH_SUCCESS_HTML = """<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>AgyDroid</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    background-color: #0A0B0E;
    color: #E8EAF0;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif;
    display: flex;
    align-items: center;
    justify-content: center;
    min-height: 100vh;
    padding: 24px;
  }
  .card {
    background: #13151A;
    border: 1px solid #23262E;
    border-radius: 12px;
    padding: 36px 28px;
    max-width: 420px;
    width: 100%;
    text-align: center;
    box-shadow: 0 8px 32px rgba(0, 0, 0, 0.4);
  }
  .icon-wrap {
    width: 60px;
    height: 60px;
    border-radius: 50%;
    background: #191C24;
    border: 1px solid #7AA2F7;
    display: flex;
    align-items: center;
    justify-content: center;
    margin: 0 auto 20px;
  }
  .icon-wrap svg {
    width: 28px;
    height: 28px;
    stroke: #7AA2F7;
    fill: none;
    stroke-width: 2.5;
    stroke-linecap: round;
    stroke-linejoin: round;
  }
  h1 {
    font-size: 20px;
    font-weight: 600;
    margin-bottom: 8px;
    color: #E8EAF0;
    letter-spacing: -0.02em;
  }
  p {
    font-size: 14px;
    color: #7E8594;
    line-height: 1.5;
    margin-bottom: 24px;
  }
  .badge {
    display: inline-block;
    background: #191C24;
    border: 1px solid #23262E;
    color: #7AA2F7;
    font-size: 12px;
    font-weight: 500;
    padding: 6px 14px;
    border-radius: 6px;
  }
</style>
</head>
<body>
<div class="card">
  <div class="icon-wrap">
    <svg viewBox="0 0 24 24">
      <polyline points="20 6 9 17 4 12"></polyline>
    </svg>
  </div>
  <h1>Авторизация успешна</h1>
  <p>Токены получены. Вы можете закрыть эту вкладку и вернуться в AgyDroid.</p>
  <div class="badge">AgyDroid OAuth 2.0</div>
</div>
</body>
</html>"""

        private fun createDriftAuthErrorHtml(error: String): String = """<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>AgyDroid</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    background-color: #0A0B0E;
    color: #E8EAF0;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif;
    display: flex;
    align-items: center;
    justify-content: center;
    min-height: 100vh;
    padding: 24px;
  }
  .card {
    background: #13151A;
    border: 1px solid #23262E;
    border-radius: 12px;
    padding: 36px 28px;
    max-width: 420px;
    width: 100%;
    text-align: center;
    box-shadow: 0 8px 32px rgba(0, 0, 0, 0.4);
  }
  .icon-wrap {
    width: 60px;
    height: 60px;
    border-radius: 50%;
    background: #191C24;
    border: 1px solid #DC4646;
    display: flex;
    align-items: center;
    justify-content: center;
    margin: 0 auto 20px;
  }
  .icon-wrap svg {
    width: 28px;
    height: 28px;
    stroke: #DC4646;
    fill: none;
    stroke-width: 2.5;
    stroke-linecap: round;
    stroke-linejoin: round;
  }
  h1 {
    font-size: 20px;
    font-weight: 600;
    margin-bottom: 8px;
    color: #E8EAF0;
    letter-spacing: -0.02em;
  }
  p {
    font-size: 14px;
    color: #7E8594;
    line-height: 1.5;
    margin-bottom: 24px;
  }
  .badge {
    display: inline-block;
    background: #191C24;
    border: 1px solid #23262E;
    color: #DC4646;
    font-size: 12px;
    font-weight: 500;
    padding: 6px 14px;
    border-radius: 6px;
  }
</style>
</head>
<body>
<div class="card">
  <div class="icon-wrap">
    <svg viewBox="0 0 24 24">
      <line x1="18" y1="6" x2="6" y2="18"></line>
      <line x1="6" y1="6" x2="18" y2="18"></line>
    </svg>
  </div>
  <h1>Ошибка авторизации</h1>
  <p>${error.replace("<", "&lt;").replace(">", "&gt;")}</p>
  <div class="badge">AgyDroid OAuth 2.0</div>
</div>
</body>
</html>"""

        fun buildOAuthUrl(
            port: Int = DEFAULT_OAUTH_PORT,
            redirectUri: String? = null,
            clientId: String = OAUTH_CLIENT_ID
        ): String {
            val redirect = redirectUri ?: "http://localhost:$port$OAUTH_CALLBACK_PATH"
            return Uri.parse(OAUTH_AUTH_URL).buildUpon()
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", redirect)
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

    class OAuthLoopbackServer(
        preferredPort: Int = DEFAULT_OAUTH_PORT
    ) : AutoCloseable {
        private var serverSocket: ServerSocket? = null
        val port: Int
        val redirectUri: String

        init {
            val (socket, boundPort) = createSocket(preferredPort)
            serverSocket = socket
            port = boundPort
            redirectUri = "http://localhost:$port$OAUTH_CALLBACK_PATH"
            Log.i(TAG, "OAuth loopback server initialized on port $port")
        }

        private fun createSocket(preferred: Int): Pair<ServerSocket, Int> {
            return try {
                val s = ServerSocket()
                s.reuseAddress = true
                // Wildcard binding: accepts connections on 127.0.0.1 (IPv4) and [::1] (IPv6)
                s.bind(InetSocketAddress(preferred))
                Pair(s, preferred)
            } catch (e: Exception) {
                Log.w(TAG, "Could not bind wildcard port $preferred, trying 127.0.0.1", e)
                try {
                    val s = ServerSocket()
                    s.reuseAddress = true
                    s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), preferred))
                    Pair(s, preferred)
                } catch (e2: Exception) {
                    Log.w(TAG, "Could not bind preferred port $preferred, falling back to dynamic port", e2)
                    val s = ServerSocket(0)
                    Pair(s, s.localPort)
                }
            }
        }

        suspend fun waitForAuthCode(timeoutMs: Long = 300_000L): Result<String> = withContext(Dispatchers.IO) {
            val socket = serverSocket ?: return@withContext Result.failure(IllegalStateException("Server socket is closed"))
            try {
                socket.soTimeout = timeoutMs.toInt()
                while (isActive && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (e: SocketTimeoutException) {
                        return@withContext Result.failure(TimeoutException("Таймаут ожидания ответа браузера"))
                    } catch (e: SocketException) {
                        return@withContext Result.failure(CancellationException("Сервер авторизации остановлен"))
                    }

                    client.use { cl ->
                        cl.soTimeout = 10_000
                        val reader = BufferedReader(InputStreamReader(cl.getInputStream(), Charsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        Log.d(TAG, "OAuth loopback received HTTP request: $requestLine")

                        val parts = requestLine.split(" ")
                        if (parts.size < 2) return@use

                        val rawUrl = parts[1]
                        val uri = Uri.parse(
                            if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
                                rawUrl
                            } else {
                                "http://localhost$rawUrl"
                            }
                        )

                        // Accept and log headers, supporting Host: localhost, Host: 127.0.0.1, Host: [::1]
                        var hostHeader: String? = null
                        var headerLine: String?
                        while (true) {
                            headerLine = reader.readLine()
                            if (headerLine.isNullOrEmpty()) break
                            if (headerLine.startsWith("Host:", ignoreCase = true)) {
                                hostHeader = headerLine.substringAfter(":").trim()
                            }
                        }
                        Log.d(TAG, "OAuth loopback HTTP Host: $hostHeader, path: ${uri.path}")

                        if (uri.path == OAUTH_CALLBACK_PATH) {
                            val code = uri.getQueryParameter("code")
                            val error = uri.getQueryParameter("error")
                            val errorDesc = uri.getQueryParameter("error_description")

                            if (!code.isNullOrBlank()) {
                                sendHttpResponse(cl, 200, DRIFT_AUTH_SUCCESS_HTML)
                                return@withContext Result.success(code)
                            } else {
                                val msg = errorDesc ?: error ?: "Авторизация отменена пользователем"
                                sendHttpResponse(cl, 400, createDriftAuthErrorHtml(msg))
                                return@withContext Result.failure(Exception(msg))
                            }
                        } else {
                            sendHttpResponse(cl, 404, "Not Found")
                        }
                    }
                }
                Result.failure(CancellationException("Сервер авторизации остановлен"))
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                close()
            }
        }

        private fun sendHttpResponse(socket: Socket, statusCode: Int, body: String) {
            try {
                val bytes = body.toByteArray(Charsets.UTF_8)
                val statusText = if (statusCode == 200) "OK" else if (statusCode == 404) "Not Found" else "Bad Request"
                val header = "HTTP/1.1 $statusCode $statusText\r\n" +
                        "Content-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                val out = socket.getOutputStream()
                out.write(header.toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.flush()
                try {
                    Thread.sleep(100)
                } catch (ignored: InterruptedException) {}
            } catch (e: Exception) {
                Log.w(TAG, "Failed to send HTTP response", e)
            }
        }

        override fun close() {
            try {
                serverSocket?.close()
            } catch (e: Exception) {
                // Ignore
            }
            serverSocket = null
        }
    }

    class OAuthSession(
        val port: Int,
        val redirectUri: String,
        val authUrl: String,
        private val server: OAuthLoopbackServer,
        private val accountManager: AgyAccountManager
    ) {
        suspend fun waitForCompletion(setAsActive: Boolean = true): Result<GoogleAccount> {
            val codeResult = server.waitForAuthCode(300_000L)
            val code = codeResult.getOrElse { return Result.failure(it) }
            return accountManager.exchangeOAuthCodeAndAddAccount(
                authCodeOrToken = code,
                redirectUri = redirectUri,
                setAsActive = setAsActive
            )
        }

        fun cancel() {
            server.close()
        }
    }

    fun createLoopbackAuthSession(preferredPort: Int = DEFAULT_OAUTH_PORT): OAuthSession {
        val server = OAuthLoopbackServer(preferredPort)
        val redirectUri = server.redirectUri
        val authUrl = buildOAuthUrl(port = server.port, redirectUri = redirectUri)
        return OAuthSession(
            port = server.port,
            redirectUri = redirectUri,
            authUrl = authUrl,
            server = server,
            accountManager = this
        )
    }

    private val gson = Gson()
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val accountQuotas = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private val accountQuotaDetails = java.util.concurrent.ConcurrentHashMap<String, QuotaDetails>()

    fun updateAccountQuota(email: String, gemini: String, nonGemini: String, details: QuotaDetails? = null) {
        accountQuotas[email] = Pair(gemini, nonGemini)
        if (details != null) {
            accountQuotaDetails[email] = details
        }
        saveQuotasCache()
    }

    private fun saveQuotasCache() {
        try {
            val root = JsonObject()
            val quotasObj = JsonObject()
            accountQuotas.forEach { (email, pair) ->
                val pObj = JsonObject()
                pObj.addProperty("gemini", pair.first)
                pObj.addProperty("nonGemini", pair.second)
                quotasObj.add(email, pObj)
            }
            root.add("quotas", quotasObj)

            val detailsObj = JsonObject()
            accountQuotaDetails.forEach { (email, details) ->
                detailsObj.add(email, gson.toJsonTree(details))
            }
            root.add("details", detailsObj)

            writeRootFile(QUOTAS_CACHE_FILE, gson.toJson(root))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save quotas cache", e)
        }
    }

    private fun loadQuotasCache() {
        try {
            val content = readRootFile(QUOTAS_CACHE_FILE) ?: return
            val root = JsonParser.parseString(content).asJsonObject
            if (root.has("quotas")) {
                val qObj = root.getAsJsonObject("quotas")
                for (entry in qObj.entrySet()) {
                    val p = entry.value.asJsonObject
                    accountQuotas[entry.key] = Pair(
                        p.get("gemini")?.asString ?: "—",
                        p.get("nonGemini")?.asString ?: "—"
                    )
                }
            }
            if (root.has("details")) {
                val dObj = root.getAsJsonObject("details")
                for (entry in dObj.entrySet()) {
                    val det = gson.fromJson(entry.value, QuotaDetails::class.java)
                    if (det != null) {
                        accountQuotaDetails[entry.key] = det
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load quotas cache", e)
        }
    }

    fun getAccountQuota(email: String): Pair<String, String>? {
        return accountQuotas[email]
    }

    fun getAccountQuotaDetails(email: String): QuotaDetails? {
        return accountQuotaDetails[email]
    }

    suspend fun switchToNextAccount(): GoogleAccount? = withContext(Dispatchers.IO) {
        ensureInitialized()
        val all = getAccounts().filter { it.hasCredentials }
        if (all.size <= 1) {
            Log.w(TAG, "Cannot switch to next account: only ${all.size} account(s) configured")
            return@withContext null
        }

        val activeIdx = all.indexOfFirst { it.isActive }
        val nextIdx = if (activeIdx >= 0) (activeIdx + 1) % all.size else 0
        val target = all[nextIdx]

        Log.i(TAG, "Rotating account from ${all.getOrNull(activeIdx)?.email} to ${target.email}")
        val success = switchAccount(target.email)
        if (success) {
            target.copy(isActive = true)
        } else null
    }

    suspend fun getAccounts(): List<GoogleAccount> = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            if (accountQuotas.isEmpty() && accountQuotaDetails.isEmpty()) {
                loadQuotasCache()
            }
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
                val cached = accountQuotas[activeEmail]
                val details = accountQuotaDetails[activeEmail] ?: QuotaDetails()
                resultList.add(
                    GoogleAccount(
                        email = activeEmail,
                        isActive = true,
                        hasCredentials = hasCreds,
                        geminiQuota = cached?.first ?: if (hasCreds) "100%" else "—",
                        nonGeminiQuota = cached?.second ?: if (hasCreds) "100%" else "—",
                        quotaDetails = details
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
                    val cached = accountQuotas[email]
                    val details = accountQuotaDetails[email] ?: QuotaDetails()
                    resultList.add(
                        GoogleAccount(
                            email = email,
                            isActive = false,
                            hasCredentials = hasCreds,
                            geminiQuota = cached?.first ?: if (hasCreds) "100%" else "—",
                            nonGeminiQuota = cached?.second ?: if (hasCreds) "100%" else "—",
                            quotaDetails = details
                        )
                    )
                    seenEmails.add(email)
                }
            }

            // 3. Fallback discovery from disk ONLY if google_accounts.json has no accounts
            if (resultList.isEmpty()) {
                val dirsRes = RootShellManager.execute("ls -1 \"$ACCOUNTS_DIR\" 2>/dev/null")
                val dirsOut = if (dirsRes.stdout.isNotBlank()) dirsRes.stdout.lines() else emptyList()
                for (dirName in dirsOut) {
                    val email = dirName.trim()
                    if (email.contains("@") && !seenEmails.contains(email)) {
                        val hasCreds = hasCredentialsFor(email)
                        val cached = accountQuotas[email]
                        val details = accountQuotaDetails[email] ?: QuotaDetails()
                        resultList.add(
                            GoogleAccount(
                                email = email,
                                isActive = false,
                                hasCredentials = hasCreds,
                                geminiQuota = cached?.first ?: if (hasCreds) "100%" else "—",
                                nonGeminiQuota = cached?.second ?: if (hasCreds) "100%" else "—",
                                quotaDetails = details
                            )
                        )
                        seenEmails.add(email)
                    }
                }

                val credsRes = RootShellManager.execute("ls -1 \"$BASE_DIR/credentials\" 2>/dev/null")
                val credsFiles = if (credsRes.stdout.isNotBlank()) credsRes.stdout.lines() else emptyList()
                for (fileName in credsFiles) {
                    val email = fileName.removeSuffix(".json").trim()
                    if (email.contains("@") && !seenEmails.contains(email)) {
                        val hasCreds = hasCredentialsFor(email)
                        val cached = accountQuotas[email]
                        val details = accountQuotaDetails[email] ?: QuotaDetails()
                        resultList.add(
                            GoogleAccount(
                                email = email,
                                isActive = false,
                                hasCredentials = hasCreds,
                                geminiQuota = cached?.first ?: if (hasCreds) "100%" else "—",
                                nonGeminiQuota = cached?.second ?: if (hasCreds) "100%" else "—",
                                quotaDetails = details
                            )
                        )
                        seenEmails.add(email)
                    }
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

    suspend fun updateAccountAccessToken(email: String, newAccessToken: String): Unit = withContext(Dispatchers.IO) {
        if (email.isBlank()) return@withContext
        try {
            val accOauth = "$ACCOUNTS_DIR/$email/oauth_creds.json"
            val accStr = readRootFile(accOauth)
            if (!accStr.isNullOrBlank()) {
                val json = JsonParser.parseString(accStr).asJsonObject
                json.addProperty("access_token", newAccessToken)
                writeRootFile(accOauth, gson.toJson(json))
            }
            val activeEmail = getActiveEmail()
            if (email.equals(activeEmail, ignoreCase = true)) {
                val oauthStr = readRootFile(ACTIVE_OAUTH_PATH)
                if (!oauthStr.isNullOrBlank()) {
                    val json = JsonParser.parseString(oauthStr).asJsonObject
                    json.addProperty("access_token", newAccessToken)
                    writeRootFile(ACTIVE_OAUTH_PATH, gson.toJson(json))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update access token for $email", e)
        }
    }

    suspend fun getTokensForAccount(email: String): Pair<String?, String?> = withContext(Dispatchers.IO) {
        if (email.isBlank()) return@withContext Pair(null, null)
        try {
            // 1. Check account directory
            val accOauth = readRootFile("$ACCOUNTS_DIR/$email/oauth_creds.json")
            if (!accOauth.isNullOrBlank()) {
                val json = JsonParser.parseString(accOauth).asJsonObject
                val access = json.get("access_token")?.asString
                val refresh = json.get("refresh_token")?.asString
                if (!access.isNullOrBlank() || !refresh.isNullOrBlank()) {
                    return@withContext Pair(access, refresh)
                }
            }
            // 2. Check credentials directory
            val credOauth = readRootFile("$BASE_DIR/credentials/$email.json")
            if (!credOauth.isNullOrBlank()) {
                val json = JsonParser.parseString(credOauth).asJsonObject
                val access = json.get("access_token")?.asString
                val refresh = json.get("refresh_token")?.asString
                if (!access.isNullOrBlank() || !refresh.isNullOrBlank()) {
                    return@withContext Pair(access, refresh)
                }
            }
            // 3. Fallback to active tokens if matching active
            if (email.equals(getActiveEmail(), ignoreCase = true)) {
                return@withContext getActiveTokens()
            }
            Pair(null, null)
        } catch (e: Exception) {
            Log.w(TAG, "Error getting tokens for $email", e)
            Pair(null, null)
        }
    }

    suspend fun switchAccount(email: String): Boolean = withContext(Dispatchers.IO) {
        Log.i(TAG, "Switching active Google account to: $email")
        try {
            ensureInitialized()
            val accountDir = "$ACCOUNTS_DIR/$email"

            // 1. Restore secret.json if available
            val hasAccountSecret = RootShellManager.execute("test -f \"$accountDir/secret.json\" && echo YES || echo NO").stdout.contains("YES")
            if (hasAccountSecret) {
                RootShellManager.execute("cp -f \"$accountDir/secret.json\" \"$ACTIVE_SECRET_PATH\" && chmod 600 \"$ACTIVE_SECRET_PATH\"")
            }

            // 2. Restore oauth_creds.json if available in account dir
            val hasAccountOauth = RootShellManager.execute("test -f \"$accountDir/oauth_creds.json\" && echo YES || echo NO").stdout.contains("YES")
            if (hasAccountOauth) {
                RootShellManager.execute("cp -f \"$accountDir/oauth_creds.json\" \"$ACTIVE_OAUTH_PATH\" && chmod 600 \"$ACTIVE_OAUTH_PATH\"")
            }

            // 3. Restore credentials from credentials/
            val credPath = "$BASE_DIR/credentials/$email.json"
            val hasCredFile = RootShellManager.execute("test -f \"$credPath\" && echo YES || echo NO").stdout.contains("YES")
            if (hasCredFile) {
                RootShellManager.execute("cp -f \"$credPath\" \"$ACTIVE_OAUTH_PATH\" && chmod 600 \"$ACTIVE_OAUTH_PATH\" && mkdir -p \"$accountDir\" && cp -f \"$credPath\" \"$accountDir/oauth_creds.json\" && chmod 600 \"$accountDir/oauth_creds.json\"")
            }

            // Update google_accounts.json
            updateAccountsFile(activeEmail = email)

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
                    return@withContext exchangeOAuthCodeAndAddAccount(
                        authCodeOrToken = inputTrimmed,
                        targetEmail = targetEmail,
                        setAsActive = setAsActive
                    )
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
            RootShellManager.execute("mkdir -p \"$accountDir\"")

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
        setAsActive: Boolean = true,
        redirectUri: String = OAUTH_REDIRECT_URI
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

            // Auto-detect redirectUri if input is a redirect URL
            val effectiveRedirectUri = if (input.startsWith("http://") || input.startsWith("https://")) {
                try {
                    val uri = Uri.parse(input)
                    val host = uri.host ?: ""
                    if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]") {
                        val p = if (uri.port != -1) uri.port else DEFAULT_OAUTH_PORT
                        "http://localhost:$p${uri.path ?: OAUTH_CALLBACK_PATH}"
                    } else {
                        redirectUri
                    }
                } catch (e: Exception) {
                    redirectUri
                }
            } else {
                redirectUri
            }

            // Attempt exchange with primary Antigravity client ID & secret
            var exchangeResult = performTokenExchange(code, effectiveRedirectUri, OAUTH_CLIENT_ID, OAUTH_CLIENT_SECRET)

            // If invalid_client error, try backup Cloud Code Desktop client ID & secret
            if (exchangeResult.isFailure && exchangeResult.exceptionOrNull()?.message?.contains("invalid_client", ignoreCase = true) == true) {
                Log.w(TAG, "Primary Antigravity client failed, trying backup Cloud Code Desktop client...")
                exchangeResult = performTokenExchange(code, effectiveRedirectUri, BACKUP_OAUTH_CLIENT_ID, BACKUP_OAUTH_CLIENT_SECRET)
            }

            // If redirect_uri mismatch, try OOB fallback
            if (exchangeResult.isFailure && exchangeResult.exceptionOrNull()?.message?.contains("redirect_uri", ignoreCase = true) == true) {
                Log.w(TAG, "Primary redirect_uri failed, trying OOB fallback...")
                exchangeResult = performTokenExchange(code, OAUTH_REDIRECT_URI_OOB, OAUTH_CLIENT_ID, OAUTH_CLIENT_SECRET)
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

    private fun performTokenExchange(
        code: String,
        redirectUri: String,
        clientId: String = OAUTH_CLIENT_ID,
        clientSecret: String = OAUTH_CLIENT_SECRET
    ): Result<String> {
        return try {
            val body = FormBody.Builder()
                .add("client_id", clientId)
                .add("client_secret", clientSecret)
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
        val target = email.trim()
        Log.i(TAG, "Removing Google account: $target")
        try {
            ensureInitialized()
            val accountDir = "$ACCOUNTS_DIR/$target"
            val credFile = "$BASE_DIR/credentials/$target.json"

            // 1. Physically delete account directory and credential files on root shell
            val rmRes = RootShellManager.execute("rm -rf \"$accountDir\" \"$credFile\"")
            Log.i(TAG, "removeAccount rm result: code=${rmRes.exitCode}, out=${rmRes.output}")

            // 2. Clear quota in-memory caches and persist updated cache to disk
            accountQuotas.remove(target)
            accountQuotaDetails.remove(target)
            saveQuotasCache()

            // 3. Re-determine remaining accounts and select new active email if active was deleted
            val wasActive = getActiveEmail().equals(target, ignoreCase = true)
            val currentAccounts = getAccounts().filter { !it.email.equals(target, ignoreCase = true) }
            val newActive = if (wasActive) currentAccounts.firstOrNull()?.email else getActiveEmail()

            updateAccountsFile(newActiveEmail = newActive, removedEmail = target)

            if (wasActive) {
                if (newActive != null) {
                    switchAccount(newActive)
                } else {
                    // No accounts left, clean active session credentials
                    RootShellManager.execute("rm -f \"$ACTIVE_OAUTH_PATH\" \"$ACTIVE_SECRET_PATH\"")
                }
            }

            // 4. Also clean mirrored credentials in app internal storage if present
            AgyApplication.instance?.let { ctx ->
                val localCred = File(ctx.filesDir, "credentials/$target.json")
                if (localCred.exists()) localCred.delete()
                val localAccountDir = File(ctx.filesDir, "accounts/$target")
                if (localAccountDir.exists()) localAccountDir.deleteRecursively()
            }

            Log.i(TAG, "Successfully removed account: $target (wasActive: $wasActive, new active: $newActive)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove account $target", e)
            false
        }
    }

    suspend fun preseedDefaultAccount(): GoogleAccount? = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val currentActive = getActiveEmail()
            if (!currentActive.isNullOrBlank() && hasCredentialsFor(currentActive)) {
                Log.d(TAG, "Active account ($currentActive) already configured, skipping preseed")
                return@withContext null
            }

            // Check host / preseed files (/agents/.gemini first, fallback to /sdcard/.gemini)
            var oauthContent = readRootFile(HOST_OAUTH_PATH)
            var activeOauthPath = HOST_OAUTH_PATH
            var accountsContent = readRootFile(HOST_ACCOUNTS_PATH)
            if (oauthContent.isNullOrBlank()) {
                oauthContent = readRootFile(FALLBACK_HOST_OAUTH_PATH)
                if (!oauthContent.isNullOrBlank()) {
                    activeOauthPath = FALLBACK_HOST_OAUTH_PATH
                    accountsContent = readRootFile(FALLBACK_HOST_ACCOUNTS_PATH)
                }
            }
            if (oauthContent.isNullOrBlank()) {
                Log.d(TAG, "No preseed token found at $HOST_OAUTH_PATH (or $FALLBACK_HOST_OAUTH_PATH)")
                return@withContext null
            }

            var targetEmail: String? = null
            if (!accountsContent.isNullOrBlank()) {
                try {
                    val root = JsonParser.parseString(accountsContent).asJsonObject
                    if (root.has("active") && !root.get("active").isJsonNull) {
                        targetEmail = root.get("active").asString
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to parse host google_accounts.json", e)
                }
            }

            Log.i(TAG, "Preseeding default account (hint email: $targetEmail) from $activeOauthPath")
            val result = addAccount(
                targetEmail = targetEmail ?: "",
                credentialsInput = oauthContent,
                setAsActive = true
            )
            val preseeded = result.getOrNull()
            if (preseeded != null) {
                Log.i(TAG, "Preseeded default account: ${preseeded.email}")
            } else {
                Log.w(TAG, "Failed to preseed default account: ${result.exceptionOrNull()?.message}")
            }
            preseeded
        } catch (e: Exception) {
            Log.e(TAG, "preseedDefaultAccount failed", e)
            null
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private fun ensureInitialized() {
        RootShellManager.execute("mkdir -p \"$ACCOUNTS_DIR\"")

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
                    val activeDirExists = RootShellManager.execute("test -d \"$activeDir\" && echo YES || echo NO").stdout.contains("YES")
                    if (!activeDirExists) {
                        RootShellManager.execute("mkdir -p \"$activeDir\" && test -f \"$ACTIVE_SECRET_PATH\" && cp \"$ACTIVE_SECRET_PATH\" \"$activeDir/secret.json\"; test -f \"$ACTIVE_OAUTH_PATH\" && cp \"$ACTIVE_OAUTH_PATH\" \"$activeDir/oauth_creds.json\"")
                        Log.i(TAG, "Migrated initial active credentials to $activeDir")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "ensureInitialized migration check failed", e)
            }
        }
    }

    private fun hasCredentialsFor(email: String): Boolean {
        if (email.isBlank()) return false
        val check = RootShellManager.execute("test -f \"$ACCOUNTS_DIR/$email/secret.json\" -o -f \"$ACCOUNTS_DIR/$email/oauth_creds.json\" -o -f \"$BASE_DIR/credentials/$email.json\" && echo YES || echo NO")
        if (check.stdout.contains("YES")) return true
        val activeEmail = runCatching {
            val str = readRootFile(ACCOUNTS_JSON) ?: return@runCatching null
            JsonParser.parseString(str).asJsonObject.get("active")?.asString
        }.getOrNull()
        if (activeEmail.equals(email, ignoreCase = true)) {
            val activeCheck = RootShellManager.execute("test -f \"$ACTIVE_OAUTH_PATH\" -o -f \"$ACTIVE_SECRET_PATH\" && echo YES || echo NO")
            return activeCheck.stdout.contains("YES")
        }
        return false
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

            if (currentActive != null && (removedEmail == null || !currentActive.equals(removedEmail, ignoreCase = true))) {
                root.addProperty("active", currentActive)
            } else {
                root.remove("active")
            }

            // Collect all accounts
            val accountsList = mutableListOf<String>()
            val activeToKeep = root.get("active")?.takeIf { !it.isJsonNull }?.asString
            if (!activeToKeep.isNullOrBlank() && (removedEmail == null || !activeToKeep.equals(removedEmail, ignoreCase = true))) {
                accountsList.add(activeToKeep)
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
                }.trim()
                if (str.isNotEmpty() && (removedEmail == null || !str.equals(removedEmail, ignoreCase = true)) && !accountsList.any { it.equals(str, ignoreCase = true) }) {
                    accountsList.add(str)
                }
            }

            if (newEmailToAdd != null && (removedEmail == null || !newEmailToAdd.equals(removedEmail, ignoreCase = true)) && !accountsList.any { it.equals(newEmailToAdd, ignoreCase = true) }) {
                accountsList.add(newEmailToAdd.trim())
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
        try {
            val file = java.io.File(path)
            if (file.exists() && file.canRead()) {
                return file.readText()
            }
        } catch (_: Exception) {}
        if (!RootShellManager.detectRoot(forceRefresh = false).isGranted) {
            return null
        }
        val res = RootShellManager.execute("cat \"$path\" 2>/dev/null")
        return if (res.exitCode == 0 && res.output.isNotEmpty()) res.output else null
    }

    private fun writeRootFile(path: String, content: String): Boolean {
        try {
            val file = java.io.File(path)
            file.parentFile?.let { if (!it.exists()) it.mkdirs() }
            file.writeText(content)
            return true
        } catch (_: Exception) {}
        if (!RootShellManager.detectRoot(forceRefresh = false).isGranted) {
            return false
        }
        // Safe multiline write using base64 via RootShellManager with parent dir creation
        val b64 = Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP)
        val dir = java.io.File(path).parent ?: "/data/local/tmp"
        val cmd = "mkdir -p \"$dir\" && echo '$b64' | base64 -d > \"$path\" && chmod 600 \"$path\""
        val res = RootShellManager.execute(cmd)
        return res.isSuccess
    }
}
