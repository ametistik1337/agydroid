package dev.borich.agydroid.settings

import android.util.Log
import dev.borich.agydroid.AgyApplication
import java.io.File
import java.io.IOException

/**
 * Manages reading, writing, template generation, and path resolution for GEMINI.md
 * instruction files (both global ~/.gemini/GEMINI.md and project-level <workspace>/GEMINI.md).
 *
 * Adheres to Kinetix DS principles and ensures safe atomic disk writes.
 */
object GeminiRulesManager {

    private const val TAG = "GeminiRulesManager"
    const val GEMINI_FILE_NAME = "GEMINI.md"
    const val MAX_FILE_SIZE_BYTES = 5 * 1024 * 1024 // 5 MB safety ceiling

    enum class TargetScope(val id: String, val labelRu: String, val labelEn: String) {
        GLOBAL("global", "Глобальный (~/.gemini)", "Global (~/.gemini)"),
        PROJECT("project", "Проектный (Workspace)", "Project (Workspace)")
    }

    data class GeminiFileInfo(
        val file: File,
        val exists: Boolean,
        val sizeBytes: Long,
        val lineCount: Int,
        val lastModified: Long
    ) {
        val displayPath: String
            get() = file.absolutePath

        val formattedSize: String
            get() = when {
                !exists -> "0 B"
                sizeBytes < 1024 -> "$sizeBytes B"
                sizeBytes < 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f KB", sizeBytes / 1024.0)
                else -> String.format(java.util.Locale.US, "%.2f MB", sizeBytes / (1024.0 * 1024.0))
            }
    }

    /**
     * Optional override for unit testing or custom environments.
     */
    @Volatile
    var customGlobalDir: File? = null

    /**
     * Resolves the global ~/.gemini/GEMINI.md file.
     * Checks user home directory, standard Android /sdcard/.gemini, daemon tmp home,
     * or application internal storage fallback.
     */
    fun getGlobalFile(): File {
        customGlobalDir?.let { dir ->
            return File(dir, GEMINI_FILE_NAME)
        }

        // 1. Check user.home or HOME environment variable
        val envHome = System.getenv("HOME")
        val propHome = System.getProperty("user.home")
        val homeCandidate = envHome?.takeIf { it.isNotBlank() && it != "/" }
            ?: propHome?.takeIf { it.isNotBlank() && it != "/" }

        if (homeCandidate != null) {
            val candidateFile = File(homeCandidate, ".gemini/$GEMINI_FILE_NAME")
            if (candidateFile.exists()) {
                return candidateFile
            }
        }

        // 2. Primary /agents/.gemini/GEMINI.md
        val agentsGemini = File("/agents/.gemini/$GEMINI_FILE_NAME")
        if (agentsGemini.exists()) {
            return agentsGemini
        }

        // 3. Fallback Android /sdcard/.gemini/GEMINI.md
        val sdcardGemini = File("/sdcard/.gemini/$GEMINI_FILE_NAME")
        if (sdcardGemini.exists()) {
            return sdcardGemini
        }

        // 4. Daemon tmp home
        val daemonGemini = File("/data/local/tmp/agy_home/.gemini/$GEMINI_FILE_NAME")
        if (daemonGemini.exists()) {
            return daemonGemini
        }

        // 5. Default target: if HOME is specified, prefer $HOME/.gemini
        if (homeCandidate != null && !homeCandidate.startsWith("/system")) {
            return File(homeCandidate, ".gemini/$GEMINI_FILE_NAME")
        }

        // 6. Prefer /agents if directory exists or can write
        val agentsDir = File("/agents/.gemini")
        if (agentsDir.exists() || File("/agents").canWrite()) {
            return agentsGemini
        }

        // 7. Fallback on Android: /sdcard/.gemini if accessible, or app filesDir
        val sdcardDir = File("/sdcard/.gemini")
        if (sdcardDir.exists() || File("/sdcard").canWrite()) {
            return sdcardGemini
        }

        val appCtx = try { AgyApplication.instance } catch (_: Throwable) { null }
        if (appCtx != null) {
            return File(appCtx.filesDir, ".gemini/$GEMINI_FILE_NAME")
        }

        return agentsGemini
    }

    /**
     * Resolves the project-level GEMINI.md in the specified workspace directory.
     */
    fun getProjectFile(workspacePath: String): File {
        val clean = workspacePath.trim().removeSuffix("/").ifBlank { "/agents" }
        return File(clean, GEMINI_FILE_NAME)
    }

    /**
     * Resolves the target file for the given scope.
     */
    fun getFile(scope: TargetScope, workspacePath: String = ""): File {
        return when (scope) {
            TargetScope.GLOBAL -> getGlobalFile()
            TargetScope.PROJECT -> getProjectFile(workspacePath)
        }
    }

    /**
     * Returns whether the target file exists.
     */
    fun fileExists(scope: TargetScope, workspacePath: String = ""): Boolean {
        return getFile(scope, workspacePath).exists()
    }

    /**
     * Retrieves file metadata including size, lines, and existence.
     */
    fun getFileInfo(scope: TargetScope, workspacePath: String = ""): GeminiFileInfo {
        val file = getFile(scope, workspacePath)
        val exists = file.exists() && file.isFile
        val size = if (exists) file.length() else 0L
        val lineCount = if (exists) {
            try {
                file.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.count() }
            } catch (_: Exception) {
                0
            }
        } else 0
        val lastModified = if (exists) file.lastModified() else 0L

        return GeminiFileInfo(
            file = file,
            exists = exists,
            sizeBytes = size,
            lineCount = lineCount,
            lastModified = lastModified
        )
    }

    /**
     * Reads the UTF-8 content of the file. Returns empty string if the file doesn't exist.
     */
    fun loadContent(scope: TargetScope, workspacePath: String = ""): String {
        val file = getFile(scope, workspacePath)
        if (!file.exists() || !file.isFile) {
            return ""
        }
        return try {
            if (file.length() > MAX_FILE_SIZE_BYTES) {
                Log.w(TAG, "GEMINI.md exceeds maximum size limit (${file.length()} bytes)")
                file.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(MAX_FILE_SIZE_BYTES)
                    val read = reader.read(buffer, 0, MAX_FILE_SIZE_BYTES)
                    if (read > 0) String(buffer, 0, read) else ""
                }
            } else {
                file.readText(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed reading GEMINI.md at ${file.absolutePath}: ${e.message}")
            ""
        }
    }

    /**
     * Safely and atomically saves content to the target file.
     * Uses a temporary file in the same directory, then renames or overwrites atomically.
     * Guarantees cleanup of temporary files in all execution paths.
     */
    fun saveContent(scope: TargetScope, content: String, workspacePath: String = ""): Result<File> {
        val targetFile = getFile(scope, workspacePath)
        val bytes = content.toByteArray(Charsets.UTF_8)

        if (bytes.size > MAX_FILE_SIZE_BYTES) {
            return Result.failure(
                IOException("Размер файла (${bytes.size} байт) превышает лимит безопасности 5 МБ")
            )
        }

        return try {
            val parent = targetFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }

            // Atomic write: write to temp file then rename with replacement
            val tmpFile = File(parent ?: targetFile.absoluteFile.parentFile, ".${targetFile.name}.${System.currentTimeMillis()}.${java.util.UUID.randomUUID().toString().take(6)}.tmp")
            try {
                tmpFile.writeText(content, Charsets.UTF_8)

                var moved = false
                try {
                    java.nio.file.Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE
                    )
                    moved = true
                } catch (_: Exception) {
                    // ATOMIC_MOVE not supported across certain filesystem boundaries
                }

                if (!moved) {
                    try {
                        java.nio.file.Files.move(
                            tmpFile.toPath(),
                            targetFile.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING
                        )
                        moved = true
                    } catch (_: Exception) {
                        val renameSuccess = tmpFile.renameTo(targetFile)
                        if (!renameSuccess) {
                            targetFile.writeText(content, Charsets.UTF_8)
                        }
                    }
                }
            } finally {
                if (tmpFile.exists()) {
                    tmpFile.delete()
                }
            }

            Result.success(targetFile)
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving GEMINI.md to ${targetFile.absolutePath}: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Generates a clean, production-grade default template for the given scope.
     */
    fun getDefaultTemplate(scope: TargetScope, workspacePath: String = ""): String {
        return when (scope) {
            TargetScope.GLOBAL -> """
# Глобальные инструкции пользователя (~/.gemini/GEMINI.md)

## 1. Язык и коммуникация
- Всегда отвечай на русском языке, если явно не запрошено иное.
- Никаких эмодзи в интерфейсе, логах, коде и сообщениях.
- Краткие, емкие формулировки по принципам Karpathy Guidelines.

## 2. Инженерные стандарты
- Принцип наименьшей сложности: минимум кода, решающего задачу.
- Хирургические правки: модифицируй только то, что необходимо. Не трогай соседний код.
- TDD и проверяемость: проверяй изменения компиляцией и реальными юнит-тестами.
- Соответствие дизайн-системе Kinetix DS / Material 3 Expressive (моноширинный ритм, плоские темные поверхности, пружины 2-го порядка).

## 3. Среда выполнения
- Операционная система: Android с root-доступом (KernelSU / Magisk / APatch).
- Рабочие каталоги по умолчанию: /agents или проекты в /agents/projects.
""".trimIndent()

            TargetScope.PROJECT -> {
                val projectName = workspacePath.trim().removeSuffix("/").substringAfterLast("/").ifBlank { "Проект" }
                """
# Руководство проекта: $projectName (GEMINI.md)

## 1. Архитектура и структура
- Модульная архитектура с четким разделением ответственности.
- Идиоматичный код на Kotlin с поддержкой Jetpack Compose.
- Соблюдение соглашений об именовании и структуре пакетов проекта.

## 2. Дизайн и UI/UX
- Терминальный минимализм Kinetix DS, отсутствие декоративного шума и эмодзи.
- Моноширинный ритм (FontFamily.Monospace) на всех информационных и числовых поверхностях.
- Тактильный отклик и аналитические пружины (Spring ODE).

## 3. Контроль качества и проверка
- Обязательный запуск юнит-тестов перед фиксацией изменений: `./gradlew testDebugUnitTest`.
- Проверка граничных условий: пустые входные данные, сетевые сбои, права доступа к файлам.
- Никаких фиктивных заглушек и усечения сгенерированного кода.
""".trimIndent()
            }
        }
    }
}
