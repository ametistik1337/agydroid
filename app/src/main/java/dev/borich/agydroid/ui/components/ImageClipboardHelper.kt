package dev.borich.agydroid.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.widget.Toast
import androidx.core.content.FileProvider
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object ImageClipboardHelper {

    private const val FILE_PROVIDER_AUTHORITY = "dev.borich.agydroid.fileprovider"

    /**
     * Copies a local image file to the Android clipboard using FileProvider content URI.
     */
    fun copyImageFile(context: Context, file: File, label: String = "Image"): Boolean {
        return try {
            if (!file.exists()) {
                Toast.makeText(context, "Файл не найден", Toast.LENGTH_SHORT).show()
                return false
            }

            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newUri(context.contentResolver, label, uri)
            clipboard.setPrimaryClip(clip)

            Toast.makeText(context, "Изображение скопировано в буфер", Toast.LENGTH_SHORT).show()
            true
        } catch (e: Exception) {
            Toast.makeText(context, "Ошибка копирования: ${e.message}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /**
     * Copies an image given by URL or local path to the clipboard.
     * If remote, downloads via Coil, caches, and sets to clipboard.
     */
    fun copyImageUrl(context: Context, scope: CoroutineScope, url: String, label: String = "Image") {
        val cleanUrl = url.trim()
        if (cleanUrl.startsWith("/") || cleanUrl.startsWith("file://")) {
            val path = cleanUrl.removePrefix("file://")
            copyImageFile(context, File(path), label)
            return
        }

        Toast.makeText(context, "Копирование изображения...", Toast.LENGTH_SHORT).show()

        scope.launch(Dispatchers.IO) {
            try {
                val loader = ImageLoader(context)
                val request = ImageRequest.Builder(context)
                    .data(cleanUrl)
                    .allowHardware(false)
                    .build()
                val result = (loader.execute(request) as? SuccessResult)?.drawable
                val bitmap = (result as? BitmapDrawable)?.bitmap

                if (bitmap != null) {
                    val cacheDir = File(context.cacheDir, "copied_images").apply { mkdirs() }
                    val tempFile = File(cacheDir, "clip_${System.currentTimeMillis()}.png")
                    FileOutputStream(tempFile).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    withContext(Dispatchers.Main) {
                        copyImageFile(context, tempFile, label)
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Не удалось загрузить изображение для копирования", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Ошибка копирования: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
