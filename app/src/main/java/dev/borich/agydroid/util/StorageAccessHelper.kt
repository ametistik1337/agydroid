package dev.borich.agydroid.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

object StorageAccessHelper {

    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            val read = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val write = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            read && write
        }
    }

    fun createAllFilesAccessIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }

    fun createFallbackAllFilesAccessIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        } else {
            Intent(Settings.ACTION_SETTINGS)
        }
    }

    fun getLegacyStoragePermissions(): Array<String> {
        return arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
    }

    fun getAccessibleWorkspace(context: Context): String {
        if (hasAllFilesAccess(context)) {
            val ext = Environment.getExternalStorageDirectory()
            val dir = File(ext, "agydroid")
            try {
                if (!dir.exists()) dir.mkdirs()
                if (dir.exists() && dir.canWrite()) {
                    return dir.absolutePath
                }
            } catch (_: Throwable) {}
            if (ext.exists() && ext.canRead()) {
                return ext.absolutePath
            }
        }
        val appWorkspace = File(context.filesDir, "workspace")
        try {
            if (!appWorkspace.exists()) appWorkspace.mkdirs()
        } catch (_: Throwable) {}
        return appWorkspace.absolutePath
    }

    fun isPathAccessibleWithoutRoot(path: String): Boolean {
        return try {
            val f = File(path)
            if (f.exists()) {
                f.canRead() && f.canWrite()
            } else {
                var parent = f.parentFile
                while (parent != null && !parent.exists()) {
                    parent = parent.parentFile
                }
                parent != null && parent.canWrite()
            }
        } catch (_: Throwable) {
            false
        }
    }
}
