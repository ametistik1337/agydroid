package dev.borich.agydroid.settings

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.LocaleList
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

data class AppSettings(
    val theme: AppTheme = AppTheme.DARK,
    val dynamicColor: Boolean = false,
    val language: AppLanguage = AppLanguage.RU,
    val notifyOnCompletion: Boolean = true,
    val isLowVerbose: Boolean = false
)

class SettingsManager(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settingsState = MutableStateFlow(loadSettings())
    val settingsState: StateFlow<AppSettings> = _settingsState.asStateFlow()

    init {
        // Применяем сохраненный язык при инициализации
        applyLocale(_settingsState.value.language)
    }

    fun getSettings(): AppSettings = _settingsState.value

    private fun loadSettings(): AppSettings {
        val themeStr = prefs.getString(KEY_THEME, AppTheme.DARK.name) ?: AppTheme.DARK.name
        val theme = runCatching { AppTheme.valueOf(themeStr) }.getOrDefault(AppTheme.DARK)

        val dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, false)

        val langStr = prefs.getString(KEY_LANGUAGE, AppLanguage.RU.name) ?: AppLanguage.RU.name
        val language = runCatching { AppLanguage.valueOf(langStr) }.getOrDefault(AppLanguage.RU)

        val notifyOnCompletion = prefs.getBoolean(KEY_NOTIFY_COMPLETION, true)
        val isLowVerbose = prefs.getBoolean(KEY_LOW_VERBOSE, false)

        return AppSettings(
            theme = theme,
            dynamicColor = dynamicColor,
            language = language,
            notifyOnCompletion = notifyOnCompletion,
            isLowVerbose = isLowVerbose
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

    fun setLowVerbose(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOW_VERBOSE, enabled).apply()
        _settingsState.value = _settingsState.value.copy(isLowVerbose = enabled)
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
        private const val KEY_LOW_VERBOSE = "low_verbose"
    }
}
