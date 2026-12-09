package dev.borich.agydroid.settings

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.LocaleList
import dev.borich.agydroid.AgyApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class AppTheme(val id: String) {
    DARK("dark"),
    LIGHT("light"),
    SYSTEM("system")
}

enum class AppLanguage(val code: String, val nativeName: String, val englishName: String) {
    RU("ru", "Русский", "Russian"),
    EN("en", "English", "English")
}

enum class VerbosityLevel(val id: String, val label: String) {
    LOW("low", "Low"),
    MEDIUM("medium", "Medium"),
    HIGH("high", "High");

    companion object {
        fun fromId(id: String): VerbosityLevel = values().find { it.id.equals(id, ignoreCase = true) } ?: MEDIUM
    }
}

data class AppSettings(
    val theme: AppTheme = AppTheme.DARK,
    val dynamicColor: Boolean = false,
    val language: AppLanguage = AppLanguage.RU,
    val notifyOnCompletion: Boolean = true,
    val verbosity: String = "medium",
    val toolPermission: String = "always-proceed",
    val allowNonWorkspaceAccess: Boolean = true,
    val enableTerminalSandbox: Boolean = false,
    val queuedMessages: String = "send-immediately",
    val historySize: Int = 2000,
    val useG1Credits: Boolean = false,
    val pickerGrouping: String = "grouped",
    val showTips: Boolean = false,
    val defaultWorkspace: String = "/agents",
    val recentWorkspaces: List<String> = listOf("/agents", "/agents/projects", "/data/local/tmp", "/sdcard")
)

class SettingsManager(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settingsState = MutableStateFlow(loadSettings())
    val settingsState: StateFlow<AppSettings> = _settingsState.asStateFlow()

    init {
        // Safe automatic creation of /agents directory on path initialization
        runCatching { AgyApplication.ensureAgentsDirectory(context) }
        // Применяем сохраненный язык при инициализации
        applyLocale(_settingsState.value.language)
    }

    fun getSettings(): AppSettings = _settingsState.value
    val defaultWorkspace: String get() = _settingsState.value.defaultWorkspace
    val recentWorkspaces: List<String> get() = _settingsState.value.recentWorkspaces

    private fun loadSettings(): AppSettings {
        val themeStr = prefs.getString(KEY_THEME, AppTheme.DARK.name) ?: AppTheme.DARK.name
        val theme = runCatching { AppTheme.valueOf(themeStr) }.getOrDefault(AppTheme.DARK)

        val dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, false)

        val langStr = prefs.getString(KEY_LANGUAGE, AppLanguage.RU.name) ?: AppLanguage.RU.name
        val language = runCatching { AppLanguage.valueOf(langStr) }.getOrDefault(AppLanguage.RU)

        val notifyOnCompletion = prefs.getBoolean(KEY_NOTIFY_COMPLETION, true)
        val verbosity = prefs.getString(KEY_VERBOSITY, "medium") ?: "medium"
        val toolPermission = prefs.getString(KEY_TOOL_PERMISSION, "always-proceed") ?: "always-proceed"
        val allowNonWorkspaceAccess = prefs.getBoolean(KEY_ALLOW_NON_WORKSPACE, true)
        val enableTerminalSandbox = prefs.getBoolean(KEY_ENABLE_TERMINAL_SANDBOX, false)
        val queuedMessages = prefs.getString(KEY_QUEUED_MESSAGES, "send-immediately") ?: "send-immediately"
        val historySize = prefs.getInt(KEY_HISTORY_SIZE, 2000)
        val useG1Credits = prefs.getBoolean(KEY_USE_G1_CREDITS, false)
        val pickerGrouping = prefs.getString(KEY_PICKER_GROUPING, "grouped") ?: "grouped"
        val showTips = prefs.getBoolean(KEY_SHOW_TIPS, false)
        val defaultWorkspaceRaw = prefs.getString(KEY_DEFAULT_WORKSPACE, "/agents") ?: "/agents"
        val defaultWorkspace = if (defaultWorkspaceRaw == "/sdcard") "/agents" else defaultWorkspaceRaw
        val recentWorkspacesStr = prefs.getString(KEY_RECENT_WORKSPACES, null)
        val defaultRecent = listOf("/agents", "/agents/projects", "/data/local/tmp", "/sdcard")
        val recentWorkspaces = if (!recentWorkspacesStr.isNullOrBlank()) {
            val list = recentWorkspacesStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (list == listOf("/sdcard", "/data/local/tmp", "/sdcard/Download", "/sdcard/Documents")) {
                defaultRecent
            } else {
                list
            }
        } else {
            defaultRecent
        }

        return AppSettings(
            theme = theme,
            dynamicColor = dynamicColor,
            language = language,
            notifyOnCompletion = notifyOnCompletion,
            verbosity = verbosity,
            toolPermission = toolPermission,
            allowNonWorkspaceAccess = allowNonWorkspaceAccess,
            enableTerminalSandbox = enableTerminalSandbox,
            queuedMessages = queuedMessages,
            historySize = historySize,
            useG1Credits = useG1Credits,
            pickerGrouping = pickerGrouping,
            showTips = showTips,
            defaultWorkspace = defaultWorkspace,
            recentWorkspaces = recentWorkspaces
        )
    }

    fun setTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
        _settingsState.value = _settingsState.value.copy(theme = theme)
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
        _settingsState.value = _settingsState.value.copy(dynamicColor = enabled)
    }

    fun setLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.name).apply()
        _settingsState.value = _settingsState.value.copy(language = language)
        applyLocale(language)
    }

    fun setNotifyOnCompletion(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFY_COMPLETION, enabled).apply()
        _settingsState.value = _settingsState.value.copy(notifyOnCompletion = enabled)
    }

    fun setVerbosity(verbosity: String) {
        val normalized = when (verbosity.lowercase()) {
            "low" -> "low"
            "high" -> "high"
            else -> "medium"
        }
        prefs.edit()
            .putString(KEY_VERBOSITY, normalized)
            .apply()
        _settingsState.value = _settingsState.value.copy(
            verbosity = normalized
        )
    }

    fun setToolPermission(value: String) {
        prefs.edit().putString(KEY_TOOL_PERMISSION, value).apply()
        _settingsState.value = _settingsState.value.copy(toolPermission = value)
    }

    fun setAllowNonWorkspaceAccess(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_NON_WORKSPACE, enabled).apply()
        _settingsState.value = _settingsState.value.copy(allowNonWorkspaceAccess = enabled)
    }

    fun setEnableTerminalSandbox(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLE_TERMINAL_SANDBOX, enabled).apply()
        _settingsState.value = _settingsState.value.copy(enableTerminalSandbox = enabled)
    }

    fun setQueuedMessages(value: String) {
        val normalized = if (value.contains("queue", ignoreCase = true)) "queue" else "send-immediately"
        prefs.edit().putString(KEY_QUEUED_MESSAGES, normalized).apply()
        _settingsState.value = _settingsState.value.copy(queuedMessages = normalized)
    }

    fun setUseG1Credits(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_USE_G1_CREDITS, enabled).apply()
        _settingsState.value = _settingsState.value.copy(useG1Credits = enabled)
    }

    fun setPickerGrouping(value: String) {
        prefs.edit().putString(KEY_PICKER_GROUPING, value).apply()
        _settingsState.value = _settingsState.value.copy(pickerGrouping = value)
    }

    fun setDefaultWorkspace(path: String) {
        val normalized = path.trim().removeSuffix("/")
        prefs.edit().putString(KEY_DEFAULT_WORKSPACE, normalized).apply()
        _settingsState.value = _settingsState.value.copy(defaultWorkspace = normalized)
        addRecentWorkspace(normalized)
    }

    fun addRecentWorkspace(path: String) {
        val normalized = path.trim().removeSuffix("/")
        if (normalized.isBlank()) return
        val current = _settingsState.value.recentWorkspaces.toMutableList()
        current.remove(normalized)
        current.add(0, normalized)
        val limited = current.take(8)
        prefs.edit().putString(KEY_RECENT_WORKSPACES, limited.joinToString(",")).apply()
        _settingsState.value = _settingsState.value.copy(recentWorkspaces = limited)
    }

    private fun applyLocale(language: AppLanguage) {
        val targetLocale = when (language) {
            AppLanguage.RU -> Locale("ru")
            AppLanguage.EN -> Locale("en")
        }
        Locale.setDefault(targetLocale)
        val resources = context.resources
        val configuration = resources.configuration
        configuration.setLocale(targetLocale)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val localeList = LocaleList(targetLocale)
            LocaleList.setDefault(localeList)
            configuration.setLocales(localeList)
        }
        @Suppress("DEPRECATION")
        resources.updateConfiguration(configuration, resources.displayMetrics)
    }

    companion object {
        private const val PREFS_NAME = "agydroid_settings"
        private const val KEY_THEME = "app_theme"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_LANGUAGE = "app_language"
        private const val KEY_NOTIFY_COMPLETION = "notify_on_completion"
        private const val KEY_VERBOSITY = "verbosity"
        private const val KEY_TOOL_PERMISSION = "tool_permission"
        private const val KEY_ALLOW_NON_WORKSPACE = "allow_non_workspace"
        private const val KEY_ENABLE_TERMINAL_SANDBOX = "enable_terminal_sandbox"
        private const val KEY_QUEUED_MESSAGES = "queued_messages"
        private const val KEY_HISTORY_SIZE = "history_size"
        private const val KEY_USE_G1_CREDITS = "use_g1_credits"
        private const val KEY_PICKER_GROUPING = "picker_grouping"
        private const val KEY_SHOW_TIPS = "show_tips"
        private const val KEY_DEFAULT_WORKSPACE = "default_workspace"
        private const val KEY_RECENT_WORKSPACES = "recent_workspaces"
    }
}
