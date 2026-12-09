package dev.borich.agydroid

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AgyApplication : Application() {

    companion object {
        private const val TAG = "AgyApplication"
        const val CHANNEL_DAEMON_ID = "agy_daemon_channel"
        const val CHANNEL_COMPLETION_ID = "agy_completion_channel"
        lateinit var instance: AgyApplication
            private set

        /**
         * Ensures /agents directory exists.
         * Tries File.mkdirs(), then root shell if standard mkdirs fails,
         * with safe fallback to internal app storage (filesDir/agents) on non-rooted environments.
         */
        fun ensureAgentsDirectory(context: Context? = null): java.io.File {
            val agentsDir = java.io.File("/agents")
            return try {
                if (!agentsDir.exists()) {
                    val created = agentsDir.mkdirs()
                    if (!created && !agentsDir.exists()) {
                        try {
                            val res = dev.borich.agydroid.root.RootShellManager.execute("mkdir -p /agents && chmod 777 /agents")
                            if (!res.isSuccess && !agentsDir.exists()) {
                                android.util.Log.w(TAG, "Root mkdir -p /agents did not create directory: ${res.stderr}")
                            }
                        } catch (re: Throwable) {
                            android.util.Log.w(TAG, "Root execution for /agents failed: ${re.message}")
                        }
                    }
                }
                if (agentsDir.exists() && (agentsDir.canWrite() || agentsDir.canRead())) {
                    agentsDir
                } else {
                    getInternalAgentsDir(context)
                }
            } catch (e: Throwable) {
                android.util.Log.w(TAG, "Safe check for /agents failed: ${e.message}")
                getInternalAgentsDir(context)
            }
        }

        private fun getInternalAgentsDir(context: Context?): java.io.File {
            val ctx = context ?: try { instance } catch (_: Throwable) { null }
            val base = ctx?.filesDir ?: java.io.File("/data/local/tmp")
            val fallback = java.io.File(base, "agents")
            try { fallback.mkdirs() } catch (_: Throwable) {}
            return fallback
        }
    }

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settingsManager by lazy { SettingsManager(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this

        // Configure libsu for root access across Magisk, KernelSU, and APatch
        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(25)
                .setInitializers(dev.borich.agydroid.root.RootShellManager.FullRootShellInitializer::class.java)
        )

        // Safe automatic creation of /agents directory
        ensureAgentsDirectory(this)

        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val daemonChannel = NotificationChannel(
                CHANNEL_DAEMON_ID,
                getString(R.string.daemon_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.daemon_channel_desc)
                setShowBadge(false)
            }
            val completionChannel = NotificationChannel(
                CHANNEL_COMPLETION_ID,
                getString(R.string.completion_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.completion_channel_desc)
                setShowBadge(true)
                enableVibration(true)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(daemonChannel)
            manager.createNotificationChannel(completionChannel)
        }
    }
}
