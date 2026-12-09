package dev.borich.agydroid.buffer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.JsonObject
import dev.borich.agydroid.model.BufferFileType
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ToolCallInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

data class ArchiveEntryInfo(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedSizeBytes: Long
)

data class PathValidationResult(
    val exists: Boolean,
    val isFile: Boolean,
    val isDirectory: Boolean,
    val canRead: Boolean,
    val sizeBytes: Long = 0L,
    val mimeType: String? = null,
    val fileType: BufferFileType? = null,
    val errorMessage: String? = null
)

class BufferManager @JvmOverloads constructor(
    private val context: Context? = null
) {

    companion object {
        private const val TAG = "BufferManager"
        const val FILE_PROVIDER_AUTHORITY = "dev.borich.agydroid.fileprovider"

        fun formatFileSize(bytes: Long): String {
            if (bytes <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt().coerceIn(0, units.size - 1)
            val value = bytes / Math.pow(1024.0, digitGroups.toDouble())
            return String.format(Locale.US, "%.1f %s", value, units[digitGroups])
        }
    }

    val bufferDir: File by lazy {
        val base = context?.filesDir ?: File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")
        File(base, "buffer").apply {
            if (!exists()) {
                mkdirs()
                try {
                    setReadable(true, false)
                    setWritable(true, false)
                    setExecutable(true, false)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to set buffer permissions", e)
                }
            }
        }
    }

    val attachmentsDir: File by lazy {
        File(bufferDir, "attachments").apply {
            if (!exists()) {
                mkdirs()
                try {
                    setReadable(true, false)
                    setWritable(true, false)
                    setExecutable(true, false)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to set attachments permissions", e)
                }
            }
        }
    }

    val outputsDir: File by lazy {
        File(bufferDir, "outputs").apply {
            if (!exists()) {
                mkdirs()
                try {
                    setReadable(true, false)
                    setWritable(true, false)
                    setExecutable(true, false)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to set outputs permissions", e)
                }
            }
        }
    }

    val generatedDir: File by lazy {
        File(bufferDir, "generated").apply {
            if (!exists()) {
                mkdirs()
                try {
                    setReadable(true, false)
                    setWritable(true, false)
                    setExecutable(true, false)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to set generated permissions", e)
                }
            }
        }
    }

    private val registeredOutputs = java.util.concurrent.CopyOnWriteArrayList<BufferItem>()

    suspend fun saveAttachment(uri: Uri): BufferItem = withContext(Dispatchers.IO) {
        var displayName = "file_${System.currentTimeMillis()}"
        var size: Long = 0

        try {
            context?.contentResolver?.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex != -1) {
                        displayName = cursor.getString(nameIndex) ?: displayName
                    }
                    if (sizeIndex != -1) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query uri metadata: $uri", e)
        }

        val sanitizedName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(attachmentsDir, "${System.currentTimeMillis()}_$sanitizedName")

        try {
            context?.contentResolver?.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            destFile.setReadable(true, false)
            destFile.setWritable(true, false)
            if (size <= 0) {
                size = destFile.length()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy attachment from $uri to ${destFile.absolutePath}", e)
        }

        val mimeType = detectMimeType(destFile.name, context?.contentResolver?.getType(uri))
        val fileType = resolveFileType(mimeType, destFile.extension)

        BufferItem(
            id = UUID.randomUUID().toString(),
            name = displayName,
            path = destFile.absolutePath,
            uriString = uri.toString(),
            mimeType = mimeType,
            fileType = fileType,
            sizeBytes = size,
            isUserAttachment = true
        )
    }

    suspend fun saveBitmapAttachment(
        bitmap: Bitmap,
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG,
        quality: Int = 92,
        baseName: String = "photo"
    ): BufferItem = withContext(Dispatchers.IO) {
        val extension = when (format) {
            Bitmap.CompressFormat.PNG -> "png"
            Bitmap.CompressFormat.WEBP,
            Bitmap.CompressFormat.WEBP_LOSSY,
            Bitmap.CompressFormat.WEBP_LOSSLESS -> "webp"
            else -> "jpg"
        }
        val fileName = "${baseName}_${System.currentTimeMillis()}.$extension"
        val destFile = File(attachmentsDir, fileName)

        FileOutputStream(destFile).use { out ->
            bitmap.compress(format, quality, out)
        }
        destFile.setReadable(true, false)
        destFile.setWritable(true, false)

        val mimeType = if (extension == "png") "image/png" else if (extension == "webp") "image/webp" else "image/jpeg"
        val uri = getShareableUri(destFile)

        BufferItem(
            id = UUID.randomUUID().toString(),
            name = fileName,
            path = destFile.absolutePath,
            uriString = uri.toString(),
            mimeType = mimeType,
            fileType = BufferFileType.IMAGE,
            sizeBytes = destFile.length(),
            isUserAttachment = true
        )
    }

    suspend fun importLocalFile(file: File): BufferItem = withContext(Dispatchers.IO) {
        if (!file.exists()) {
            throw IllegalArgumentException("Файл не существует: ${file.absolutePath}")
        }
        if (!file.isFile) {
            throw IllegalArgumentException("Указанный путь является каталогом: ${file.absolutePath}")
        }
        if (!file.canRead()) {
            throw IllegalAccessException("Нет прав на чтение файла: ${file.absolutePath}")
        }

        val size = file.length()
        val maxSizeBytes = 500L * 1024 * 1024 // 500 MB limit
        if (size > maxSizeBytes) {
            throw IllegalArgumentException("Размер файла (${formatFileSize(size)}) превышает лимит 500 МБ")
        }

        val targetFile = try {
            if (file.parentFile?.canonicalPath == attachmentsDir.canonicalPath) {
                file
            } else {
                val sanitizedName = file.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val destFile = File(attachmentsDir, "${System.currentTimeMillis()}_$sanitizedName")
                file.inputStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                }
                destFile.setReadable(true, false)
                destFile.setWritable(true, false)
                destFile
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to copy local file into buffer attachmentsDir, using direct path fallback", e)
            file
        }

        val mimeType = detectMimeType(targetFile.name)
        val fileType = resolveFileType(mimeType, targetFile.extension)
        val shareableUri = getShareableUri(targetFile)

        BufferItem(
            id = UUID.randomUUID().toString(),
            name = file.name,
            path = targetFile.absolutePath,
            uriString = shareableUri.toString(),
            mimeType = mimeType,
            fileType = fileType,
            sizeBytes = targetFile.length(),
            isUserAttachment = true
        )
    }

    fun validatePath(path: String): PathValidationResult {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) {
            return PathValidationResult(
                exists = false,
                isFile = false,
                isDirectory = false,
                canRead = false
            )
        }

        val file = File(trimmed)
        if (!file.exists()) {
            return PathValidationResult(
                exists = false,
                isFile = false,
                isDirectory = false,
                canRead = false,
                errorMessage = "Файл не найден"
            )
        }

        if (file.isDirectory) {
            return PathValidationResult(
                exists = true,
                isFile = false,
                isDirectory = true,
                canRead = file.canRead(),
                mimeType = "inode/directory",
                fileType = BufferFileType.OTHER,
                errorMessage = "Каталог"
            )
        }

        if (!file.canRead()) {
            return PathValidationResult(
                exists = true,
                isFile = true,
                isDirectory = false,
                canRead = false,
                sizeBytes = file.length(),
                errorMessage = "Нет прав на чтение"
            )
        }

        val size = file.length()
        val mime = detectMimeType(file.name)
        val type = resolveFileType(mime, file.extension)

        return PathValidationResult(
            exists = true,
            isFile = true,
            isDirectory = false,
            canRead = true,
            sizeBytes = size,
            mimeType = mime,
            fileType = type
        )
    }

    fun getPopularFolders(): List<String> {
        return listOf(
            "/agents",
            "/agents/projects",
            "/agents/Pictures",
            "/agents/Download",
            "/sdcard/Download",
            "/sdcard/DCIM",
            "/sdcard/Pictures",
            "/sdcard/Documents",
            "/storage/emulated/0"
        )
    }

    fun getPathSuggestions(partialPath: String, maxResults: Int = 15): List<File> {
        val trimmed = partialPath.trim()
        if (trimmed.isEmpty()) return emptyList()

        try {
            val file = File(trimmed)
            val (dir, prefix) = if (trimmed.endsWith(File.separator) || (file.exists() && file.isDirectory)) {
                file to ""
            } else {
                val parent = file.parentFile ?: File("/")
                parent to file.name
            }

            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return emptyList()

            val files = dir.listFiles { f ->
                if (prefix.isEmpty()) {
                    !f.name.startsWith(".")
                } else {
                    f.name.startsWith(prefix, ignoreCase = true)
                }
            } ?: return emptyList()

            return files.sortedWith(
                compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) })
            ).take(maxResults)
        } catch (e: Exception) {
            Log.w(TAG, "Error listing path suggestions for $partialPath", e)
            return emptyList()
        }
    }

    suspend fun registerOutputFile(file: File): BufferItem = withContext(Dispatchers.IO) {
        val mimeType = detectMimeType(file.name)
        val fileType = resolveFileType(mimeType, file.extension)
        val item = BufferItem(
            id = UUID.randomUUID().toString(),
            name = file.name,
            path = file.absolutePath,
            uriString = Uri.fromFile(file).toString(),
            mimeType = mimeType,
            fileType = fileType,
            sizeBytes = file.length(),
            isUserAttachment = false
        )
        registeredOutputs.add(item)
        item
    }

    suspend fun registerGeneratedImage(file: File): BufferItem = withContext(Dispatchers.IO) {
        val item = BufferItem(
            id = UUID.randomUUID().toString(),
            name = file.name,
            path = file.absolutePath,
            uriString = Uri.fromFile(file).toString(),
            mimeType = "image/png",
            fileType = BufferFileType.IMAGE,
            sizeBytes = file.length(),
            isUserAttachment = false
        )
        registeredOutputs.add(item)
        item
    }

    fun detectMimeType(fileName: String, fallbackMime: String? = null): String {
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (extension.isNotEmpty()) {
            val fromMap = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            if (!fromMap.isNullOrEmpty()) return fromMap
        }

        return when (extension) {
            "kt", "kts" -> "text/x-kotlin"
            "rs" -> "text/x-rust"
            "sh", "bash", "zsh" -> "text/x-shellscript"
            "py" -> "text/x-python"
            "json" -> "application/json"
            "md" -> "text/markdown"
            "log" -> "text/plain"
            "apk" -> "application/vnd.android.package-archive"
            "7z" -> "application/x-7z-compressed"
            "rar" -> "application/vnd.rar"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "csv" -> "text/csv"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            else -> fallbackMime ?: "application/octet-stream"
        }
    }

    fun resolveFileType(mimeType: String, extension: String): BufferFileType {
        val ext = extension.lowercase(Locale.US)

        return when {
            mimeType.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "svg") ->
                BufferFileType.IMAGE

            mimeType.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "flv") ->
                BufferFileType.VIDEO

            mimeType.startsWith("audio/") || ext in setOf("mp3", "wav", "ogg", "m4a", "flac", "aac") ->
                BufferFileType.AUDIO

            ext == "pdf" || mimeType == "application/pdf" ->
                BufferFileType.DOCUMENT

            ext in setOf("pptx", "ppt") || mimeType.contains("presentation") ->
                BufferFileType.PRESENTATION

            ext in setOf("xlsx", "xls", "csv", "tsv") || mimeType.contains("spreadsheet") ->
                BufferFileType.SPREADSHEET

            ext in setOf("docx", "doc", "odt", "rtf") || mimeType.contains("wordprocessingml") ->
                BufferFileType.DOCUMENT

            ext in setOf("zip", "tar", "gz", "tgz", "7z", "rar", "bz2", "xz", "apk") ||
                    mimeType.contains("zip") || mimeType.contains("tar") || mimeType.contains("compressed") ->
                BufferFileType.ARCHIVE

            ext in setOf("kt", "kts", "java", "py", "rs", "go", "c", "cpp", "h", "hpp", "js", "ts", "html", "css", "sh", "sql", "json", "xml", "yaml", "yml", "gradle") ->
                BufferFileType.CODE

            mimeType.startsWith("text/") || ext in setOf("txt", "md", "log", "conf", "ini", "properties") ->
                BufferFileType.TEXT

            else -> BufferFileType.OTHER
        }
    }

    fun extractReferencedFiles(content: String, toolCalls: List<ToolCallInfo>): List<BufferItem> {
        val detectedPaths = mutableSetOf<String>()

        // 0. Include any registered output items whose file exists on disk
        for (item in registeredOutputs) {
            if (File(item.path).exists()) {
                detectedPaths.add(item.path)
            }
        }

        // 1. Tool calls extraction (e.g. write_file, edit_file, generate_image)
        val gson = Gson()
        for (tool in toolCalls) {
            try {
                if (tool.name in setOf("write_file", "edit_file", "create_file")) {
                    val jsonObj = gson.fromJson(tool.arguments, JsonObject::class.java)
                    val pathElem = jsonObj?.get("Path") ?: jsonObj?.get("path")
                    val pathStr = pathElem?.asString
                    if (!pathStr.isNullOrBlank()) {
                        detectedPaths.add(pathStr)
                    }
                } else if (tool.name == "generate_image") {
                    tool.output?.let { out ->
                        val mdMatch = Regex("""!?\[([^\]]+)\]\((?:file://)?(/[^\s)]+)\)""").find(out)
                        if (mdMatch != null) {
                            detectedPaths.add(mdMatch.groupValues[2])
                        }
                        for (match in Regex("""(?<![\w/])(/(?:agents|data|sdcard|storage|tmp)[a-zA-Z0-9_\-./]+[a-zA-Z0-9_\-])""").findAll(out)) {
                            val candidate = match.groupValues[1]
                            if (File(candidate).exists()) {
                                detectedPaths.add(candidate)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // Ignore parse errors
            }
        }

        // 2. Markdown links and images: ![label](file:///path) or [label](/path)
        val mdLinkRegex = Regex("""!?\[([^\]]+)\]\((?:file://)?(/[^\s)]+)\)""")
        for (match in mdLinkRegex.findAll(content)) {
            val path = match.groupValues[2]
            detectedPaths.add(path)
        }

        // 3. Absolute path mentions in buffer or typical output locations
        val absPathRegex = Regex("""(?<![\w/])(/(?:agents|data|sdcard|storage|tmp)[a-zA-Z0-9_\-./]+[a-zA-Z0-9_\-])""")
        for (match in absPathRegex.findAll(content)) {
            val candidate = match.groupValues[1]
            // Exclude common binary paths
            if (!candidate.startsWith("/system") && !candidate.startsWith("/product") && !candidate.endsWith(".so")) {
                detectedPaths.add(candidate)
            }
        }

        // 4. Verify existing files and convert to BufferItem
        val results = mutableListOf<BufferItem>()
        for (path in detectedPaths) {
            val file = File(path)
            if (file.exists() && file.isFile && file.length() > 0) {
                val mime = detectMimeType(file.name)
                val type = if (mime.startsWith("image/") || file.extension.lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg", "webp")) {
                    BufferFileType.IMAGE
                } else {
                    resolveFileType(mime, file.extension)
                }
                results.add(
                    BufferItem(
                        id = UUID.nameUUIDFromBytes(file.absolutePath.toByteArray()).toString(),
                        name = file.name,
                        path = file.absolutePath,
                        uriString = Uri.fromFile(file).toString(),
                        mimeType = mime,
                        fileType = type,
                        sizeBytes = file.length(),
                        isUserAttachment = false
                    )
                )
            }
        }

        return results
    }

    suspend fun readTextPreview(file: File, maxLines: Int = 300, maxBytes: Int = 50_000): String = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || !file.canRead()) return@withContext "Cannot read file: ${file.absolutePath}"
            val length = file.length()
            if (length > maxBytes) {
                file.bufferedReader().useLines { lines ->
                    lines.take(maxLines).joinToString("\n") + "\n\n... [Truncated: showing first $maxLines lines (${formatFileSize(length)} total)]"
                }
            } else {
                file.readText()
            }
        } catch (e: Exception) {
            "Error reading file content: ${e.message}"
        }
    }

    suspend fun getArchiveEntries(file: File): List<ArchiveEntryInfo> = withContext(Dispatchers.IO) {
        try {
            if (!file.exists()) return@withContext emptyList()
            val entries = mutableListOf<ArchiveEntryInfo>()
            ZipFile(file).use { zip ->
                val enumEntries = zip.entries()
                while (enumEntries.hasMoreElements()) {
                    val entry = enumEntries.nextElement()
                    entries.add(
                        ArchiveEntryInfo(
                            name = entry.name,
                            isDirectory = entry.isDirectory,
                            sizeBytes = entry.size,
                            compressedSizeBytes = entry.compressedSize
                        )
                    )
                }
            }
            entries.sortedBy { it.isDirectory }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read zip archive: ${file.absolutePath}", e)
            emptyList()
        }
    }

    fun getShareableUri(file: File): Uri {
        return try {
            val ctx = context ?: return Uri.fromFile(file)
            val authority = "${ctx.packageName}.fileprovider"
            FileProvider.getUriForFile(ctx, authority, file)
        } catch (e: Exception) {
            Log.w(TAG, "FileProvider failed, fallback to Uri.fromFile", e)
            Uri.fromFile(file)
        }
    }

    fun createViewIntent(item: BufferItem): Intent {
        val file = File(item.path)
        val uri = getShareableUri(file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun createShareIntent(item: BufferItem): Intent {
        val file = File(item.path)
        val uri = getShareableUri(file)
        return Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
