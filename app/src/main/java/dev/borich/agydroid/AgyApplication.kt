package dev.borich.agydroid

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AgyApplication : Application() {

    companion object {
        const val CHANNEL_DAEMON_ID = "agy_daemon_channel"
        const val CHANNEL_COMPLETION_ID = "agy_completion_channel"
        lateinit var instance: AgyApplication
            private set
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
