package dev.borich.agydroid.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

object ImageShareSaveHelper {

    private const val FILE_PROVIDER_AUTHORITY = "dev.borich.agydroid.fileprovider"

    fun resolveImageSource(context: Context, source: String): Any {
        val trimmed = source.trim().trim('`', '"', '\'', '<', '>', '(', ')')
        if (trimmed.startsWith("data:image/") && trimmed.contains(";base64,")) {
            return try {
                val base64Part = trimmed.substringAfter(";base64,")
                android.util.Base64.decode(base64Part, android.util.Base64.DEFAULT)
            } catch (e: Exception) {
                trimmed
            }
        }
        if (trimmed.startsWith("file://")) {
            return File(trimmed.removePrefix("file://"))
        }
        if (trimmed.startsWith("/")) {
            return File(trimmed)
        }
        if (trimmed.startsWith("content://")) {
            return android.net.Uri.parse(trimmed)
        }
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            val inFiles = File(context.filesDir, trimmed)
            if (inFiles.exists()) return inFiles
            val inBuffer = File(context.filesDir, "buffer/$trimmed")
            if (inBuffer.exists()) return inBuffer
            val inOutputs = File(context.filesDir, "buffer/outputs/$trimmed")
            if (inOutputs.exists()) return inOutputs
            val inGenerated = File(context.filesDir, "buffer/generated/$trimmed")
            if (inGenerated.exists()) return inGenerated
            val inGeneratedImages = File(context.filesDir, "buffer/generated_images/$trimmed")
            if (inGeneratedImages.exists()) return inGeneratedImages
        }
        return trimmed
    }

    fun isStandaloneImagePath(str: String): Boolean {
        val clean = str.trim().trim('`', '"', '\'', '<', '>', '(', ')')
        if (clean.startsWith("data:image/") && clean.contains(";base64,")) return true

        val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "svg")

        val isPathOrUrl = clean.startsWith("/") ||
                clean.startsWith("file://") ||
                clean.startsWith("content://") ||
                clean.startsWith("http://") ||
                clean.startsWith("https://")

        if (!isPathOrUrl) return false

        val ext = clean.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
        if (ext in imageExtensions) return true

        if (clean.startsWith("/") || clean.startsWith("file://")) {
            val f = File(clean.removePrefix("file://"))
            if (f.exists() && f.isFile && f.length() > 0) {
                val fExt = f.extension.lowercase()
                if (fExt in imageExtensions) return true
            }
        }
        return false
    }

    fun copyImage(context: Context, scope: CoroutineScope, source: String, label: String = "image") {
        ImageClipboardHelper.copyImageUrl(context, scope, source, label)
    }

    fun shareImage(context: Context, scope: CoroutineScope, source: String, label: String = "image") {
        val clean = source.trim()
        if (clean.startsWith("/") || clean.startsWith("file://")) {
            val path = clean.removePrefix("file://")
            val file = File(path)
            if (file.exists() && file.isFile) {
                shareFile(context, file, label)
                return
            }
        }

        Toast.makeText(context, "подготовка к отправке…", Toast.LENGTH_SHORT).show()

        scope.launch(Dispatchers.IO) {
            try {
                val bytes = getImageBytes(context, clean)
                if (bytes == null || bytes.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "не удалось подготовить изображение", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val cacheDir = File(context.cacheDir, "shared_images").apply { mkdirs() }
                val ext = detectExtension(clean, bytes)
                val tempFile = File(cacheDir, "share_${System.currentTimeMillis()}.$ext")
                tempFile.writeBytes(bytes)

                withContext(Dispatchers.Main) {
                    shareFile(context, tempFile, label)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "ошибка: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun shareFile(context: Context, file: File, label: String) {
        try {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "поделиться: $label")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "ошибка отправки: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun saveImage(context: Context, scope: CoroutineScope, source: String, defaultName: String = "agydroid_image") {
        Toast.makeText(context, "сохранение изображения…", Toast.LENGTH_SHORT).show()

        scope.launch(Dispatchers.IO) {
            try {
                val bytes = getImageBytes(context, source.trim())
                if (bytes == null || bytes.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "не удалось получить данные изображения", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val ext = detectExtension(source, bytes)
                val mimeType = if (ext == "png") "image/png" else if (ext == "jpg" || ext == "jpeg") "image/jpeg" else "image/*"
                val sanitizedName = defaultName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40)
                val fileName = if (sanitizedName.endsWith(".$ext", ignoreCase = true)) sanitizedName else "${sanitizedName}_${System.currentTimeMillis()}.$ext"

                val success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/agydroid")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        resolver.openOutputStream(uri)?.use { out ->
                            out.write(bytes)
                        }
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        true
                    } else false
                } else {
                    val picturesDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "agydroid").apply { mkdirs() }
                    val targetFile = File(picturesDir, fileName)
                    FileOutputStream(targetFile).use { out ->
                        out.write(bytes)
                    }
                    MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), arrayOf(mimeType), null)
                    true
                }

                withContext(Dispatchers.Main) {
                    if (success) {
                        Toast.makeText(context, "сохранено в Pictures/agydroid", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "не удалось сохранить файл", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "ошибка сохранения: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private suspend fun getImageBytes(context: Context, source: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            if (source.startsWith("data:image/") && source.contains(";base64,")) {
                val b64 = source.substringAfter(";base64,")
                return@withContext android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            }
            if (source.startsWith("/") || source.startsWith("file://")) {
                val file = File(source.removePrefix("file://"))
                if (file.exists() && file.isFile) {
                    return@withContext file.readBytes()
                }
            }
            if (source.startsWith("content://")) {
                context.contentResolver.openInputStream(android.net.Uri.parse(source))?.use { input ->
                    return@withContext input.readBytes()
                }
            }
            // Remote download via Coil
            val loader = ImageLoader(context)
            val request = ImageRequest.Builder(context)
                .data(source)
                .allowHardware(false)
                .build()
            val result = (loader.execute(request) as? SuccessResult)?.drawable
            val bitmap = (result as? BitmapDrawable)?.bitmap
            if (bitmap != null) {
                val stream = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                return@withContext stream.toByteArray()
            }
        } catch (_: Exception) {}
        null
    }

    private fun detectExtension(source: String, bytes: ByteArray): String {
        if (source.startsWith("data:image/")) {
            val sub = source.substringAfter("data:image/").substringBefore(";")
            if (sub.isNotBlank()) return sub
        }
        val ext = source.substringBefore('?').substringAfterLast('.', "")
        if (ext.length in 3..4) return ext.lowercase()
        // Check magic numbers
        if (bytes.size > 4) {
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte()) return "png"
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "jpg"
            if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte()) return "gif"
            if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte()) return "webp"
        }
        return "png"
    }
}
