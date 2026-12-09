package dev.borich.agydroid.root

import android.content.Context
import android.os.Build
import android.util.Log
import com.topjohnwu.superuser.Shell
import java.io.File
import java.util.concurrent.TimeUnit

enum class RootProvider(val displayName: String) {
    KERNEL_SU("KernelSU"),
    MAGISK("Magisk"),
    APATCH("APatch"),
    GENERIC_SU("Generic Root"),
    NONE("No Root")
}

data class RootStatus(
    val isGranted: Boolean = false,
    val provider: RootProvider = RootProvider.NONE,
    val version: String = "",
    val isMountMasterSupported: Boolean = false,
    val selinuxContext: String = "",
    val hasBusybox: Boolean = false,
    val hasTermux: Boolean = false
) {
    val description: String
        get() = if (isGranted) {
            val base = "${provider.displayName} $version".trim()
            val extras = mutableListOf<String>()
            if (isMountMasterSupported) extras.add("global mount")
            if (hasBusybox) extras.add("busybox")
            if (hasTermux) extras.add("termux")
            if (extras.isNotEmpty()) "$base (${extras.joinToString(", ")})" else base
        } else {
            "No root access granted"
        }
}

data class CommandResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val isRoot: Boolean
) {
    val isSuccess: Boolean get() = exitCode == 0
    val output: String get() = if (stdout.isNotBlank()) stdout else stderr
}

/**
 * Universal Root Shell Manager for Magisk, KernelSU (KSU), and APatch.
 * Guarantees:
 * 1. Global mount master namespace (isolated storage bypass).
 * 2. Complete Linux PATH merging system, Magisk, KernelSU, APatch, and Termux binaries.
 * 3. Robust execution with fallback chain (libsu -> direct su -> sh).
 * 4. Safe single-subshell execution preventing nested su-in-su deadlocks.
 */
object RootShellManager {

    private const val TAG = "RootShellManager"

    const val FULL_PATH = "/data/adb/ksu/bin:" +
            "/data/adb/magisk:" +
            "/data/adb/ap/bin:" +
            "/data/data/com.termux/files/usr/bin:" +
            "/sbin:" +
            "/system/sbin:" +
            "/system/bin:" +
            "/system/xbin:" +
            "/vendor/bin:" +
            "/odm/bin:" +
            "/product/bin:" +
            "/apex/com.android.runtime/bin:" +
            "/apex/com.android.art/bin:" +
            "/data/local/tmp"

    @Volatile
    private var cachedStatus: RootStatus? = null

    @Volatile
    private var lastDetectTimestampMs: Long = 0L

    private val shellExecutor: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "RootShellWorker").apply { isDaemon = true }
        }

    /**
     * libsu Initializer configured in AgyApplication.
     * Injects the unified PATH and terminal environment into every persistent root shell.
     */
    class FullRootShellInitializer : Shell.Initializer() {
        override fun onInit(context: Context, shell: Shell): Boolean {
            try {
                shell.newJob().add(
                    "export PATH=\"$FULL_PATH:\$PATH\"",
                    "export USER=root",
                    "export HOME=/data/local/tmp",
                    "export TMPDIR=/data/local/tmp",
                    "export TERM=xterm-256color",
                    "export LC_ALL=C.UTF-8",
                    "export LANG=C.UTF-8",
                    "umask 022"
                ).exec()
            } catch (e: Exception) {
                Log.w(TAG, "Error initializing root shell environment: ${e.message}")
            }
            return true
        }
    }

    /**
     * Checks if executing in a real Android environment rather than desktop JVM unit tests.
     */
    fun isAndroidEnvironment(): Boolean = File("/system/bin/sh").exists() || File("/data/adb").exists()

    /**
     * Detects root availability, root provider (Magisk/KernelSU/APatch), version, and capabilities.
     */
    fun detectRoot(forceRefresh: Boolean = false): RootStatus {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedStatus != null && (cachedStatus!!.isGranted || now - lastDetectTimestampMs < 15_000L)) {
            return cachedStatus!!
        }

        var isGranted = false
        var provider = RootProvider.NONE
        var version = ""
        var isMountMaster = false
        var selinuxContext = ""
        var hasBusybox = false
        var hasTermux = false

        if (!isAndroidEnvironment()) {
            val nonAndroidStatus = RootStatus(isGranted = false, provider = RootProvider.NONE)
            cachedStatus = nonAndroidStatus
            return nonAndroidStatus
        }

        // 1. Try checking via libsu
        try {
            val shell = Shell.getShell()
            if (shell.isRoot) {
                isGranted = true
            }
        } catch (e: Exception) {
            Log.d(TAG, "libsu getShell failed during detection: ${e.message}")
        }

        // 2. Direct su probe fallback
        if (!isGranted) {
            try {
                val p = ProcessBuilder("su", "-c", "id").apply {
                    redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                }.start()
                val out = p.inputStream.bufferedReader().readText()
                val code = p.waitFor()
                if (code == 0 && (out.contains("uid=0") || out.contains("root"))) {
                    isGranted = true
                }
            } catch (_: Exception) {}
        }

        if (isGranted) {
            // Determine provider via su -v
            val suV = try {
                val res = Shell.cmd("su -v 2>/dev/null").exec()
                res.out.firstOrNull()?.trim() ?: ""
            } catch (_: Exception) { "" }

            val effectiveSuV = if (suV.isNotBlank()) suV else {
                try {
                    val p = ProcessBuilder("su", "-v").start()
                    p.inputStream.bufferedReader().readText().trim()
                } catch (_: Exception) { "" }
            }

            when {
                effectiveSuV.contains("KernelSU", ignoreCase = true) || File("/data/adb/ksud").exists() || File("/data/adb/ksu").exists() -> {
                    provider = RootProvider.KERNEL_SU
                    version = effectiveSuV.ifBlank { "KernelSU" }
                }
                effectiveSuV.contains("MAGISK", ignoreCase = true) || File("/data/adb/magisk").exists() -> {
                    provider = RootProvider.MAGISK
                    version = effectiveSuV.ifBlank { "Magisk" }
                }
                effectiveSuV.contains("APATCH", ignoreCase = true) || File("/data/adb/ap").exists() -> {
                    provider = RootProvider.APATCH
                    version = effectiveSuV.ifBlank { "APatch" }
                }
                else -> {
                    provider = RootProvider.GENERIC_SU
                    version = effectiveSuV.ifBlank { "su" }
                }
            }

            // Check mount-master support
            isMountMaster = try {
                val res = Shell.cmd("su --mount-master -c 'id' 2>/dev/null").exec()
                res.isSuccess && res.out.any { it.contains("uid=0") }
            } catch (_: Exception) {
                try {
                    val p = ProcessBuilder("su", "--mount-master", "-c", "id").start()
                    val out = p.inputStream.bufferedReader().readText()
                    p.waitFor() == 0 && out.contains("uid=0")
                } catch (_: Exception) { false }
            }

            // Get SELinux context
            selinuxContext = try {
                val res = Shell.cmd("id -Z 2>/dev/null").exec()
                res.out.firstOrNull()?.trim() ?: ""
            } catch (_: Exception) { "" }

            // Check tool availability
            hasBusybox = File("/data/adb/ksu/bin/busybox").exists() ||
                    File("/data/adb/magisk/busybox").exists() ||
                    File("/data/adb/ap/bin/busybox").exists() ||
                    File("/system/xbin/busybox").exists() ||
                    File("/system/bin/busybox").exists()

            hasTermux = File("/data/data/com.termux/files/usr/bin").exists()
        }

        val status = RootStatus(
            isGranted = isGranted,
            provider = provider,
            version = version,
            isMountMasterSupported = isMountMaster,
            selinuxContext = selinuxContext,
            hasBusybox = hasBusybox,
            hasTermux = hasTermux
        )
        cachedStatus = status
        lastDetectTimestampMs = System.currentTimeMillis()
        return status
    }

    /**
     * Executes a command with full root privileges and environment setup.
     * Uses libsu first, falling back to direct su process with mount master,
     * and ultimately falling back to sh if root is completely unavailable.
     */
    fun execute(
        command: String,
        workingDir: String? = null,
        timeoutSeconds: Long = 15
    ): CommandResult {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return CommandResult("", "", 0, false)
        }

        // Build effective command with working directory transition
        val effectiveCmd = if (!workingDir.isNullOrBlank()) {
            "cd \"$workingDir\" 2>/dev/null; $command"
        } else {
            command
        }

        // Strategy 1: libsu persistent shell with timeout protection
        try {
            var shell = Shell.getCachedShell()
            if (shell == null || !shell.isRoot) {
                shell?.close()
                shell = Shell.getShell()
            }
            if (shell.isRoot) {
                val future = shellExecutor.submit<CommandResult> {
                    val res = Shell.cmd(effectiveCmd).exec()
                    CommandResult(
                        stdout = res.out.joinToString("\n").trim(),
                        stderr = res.err.joinToString("\n").trim(),
                        exitCode = res.code,
                        isRoot = true
                    )
                }
                return try {
                    future.get(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
                } catch (te: java.util.concurrent.TimeoutException) {
                    future.cancel(true)
                    Log.w(TAG, "libsu execution timed out after ${timeoutSeconds}s: $command")
                    CommandResult(
                        stdout = "",
                        stderr = "Команда превысила таймаут (${timeoutSeconds}с)",
                        exitCode = 124,
                        isRoot = true
                    )
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "libsu execution fallback triggered: ${e.message}")
        }

        // Strategy 2: Direct ProcessBuilder with su (--mount-master or -c)
        val rootStatus = detectRoot(forceRefresh = false)
        if (rootStatus.isGranted) {
            val suInvocations = mutableListOf<List<String>>()
            if (rootStatus.isMountMasterSupported) {
                suInvocations.add(listOf("su", "--mount-master", "-c", effectiveCmd))
                suInvocations.add(listOf("su", "-M", "-c", effectiveCmd))
            }
            suInvocations.add(listOf("su", "-c", effectiveCmd))

            for (suCmd in suInvocations) {
                try {
                    val pb = ProcessBuilder(suCmd)
                    val env = pb.environment()
                    env["PATH"] = "$FULL_PATH:" + (env["PATH"] ?: "")
                    env["USER"] = "root"
                    env["HOME"] = "/data/local/tmp"
                    env["TMPDIR"] = "/data/local/tmp"
                    env["TERM"] = "xterm-256color"
                    env["LC_ALL"] = "C.UTF-8"
                    env["LANG"] = "C.UTF-8"

                    if (!workingDir.isNullOrBlank()) {
                        val dir = File(workingDir)
                        if (dir.exists() && dir.isDirectory) pb.directory(dir)
                    }

                    val proc = pb.start()
                    val (stdout, stderr, exitCode) = readProcessOutput(proc, timeoutSeconds)

                    // Check if su succeeded (if invalid option, try next su variant)
                    if (stderr.contains("invalid option") || stderr.contains("Unknown option")) {
                        continue
                    }

                    return CommandResult(
                        stdout = stdout,
                        stderr = stderr,
                        exitCode = exitCode,
                        isRoot = true
                    )
                } catch (e: Exception) {
                    Log.d(TAG, "su invocation failed (${suCmd.joinToString(" ")}): ${e.message}")
                }
            }
        }

        // Strategy 3: Standard non-root shell fallback
        return try {
            val pb = ProcessBuilder("sh", "-c", effectiveCmd)
            val env = pb.environment()
            env["PATH"] = "$FULL_PATH:" + (env["PATH"] ?: "")
            if (!workingDir.isNullOrBlank()) {
                val dir = File(workingDir)
                if (dir.exists() && dir.isDirectory) pb.directory(dir)
            }
            val proc = pb.start()
            val (stdout, stderr, exitCode) = readProcessOutput(proc, timeoutSeconds)
            CommandResult(
                stdout = stdout,
                stderr = stderr,
                exitCode = exitCode,
                isRoot = false
            )
        } catch (e: Exception) {
            CommandResult(
                stdout = "",
                stderr = "Execution error: ${e.message}",
                exitCode = -1,
                isRoot = false
            )
        }
    }

    private fun readProcessOutput(proc: Process, timeoutSeconds: Long = 15L): Triple<String, String, Int> {
        var stdout = ""
        var stderr = ""
        val outThread = Thread {
            stdout = try {
                proc.inputStream.bufferedReader().use { it.readText() }.trim()
            } catch (_: Exception) { "" }
        }
        val errThread = Thread {
            stderr = try {
                proc.errorStream.bufferedReader().use { it.readText() }.trim()
            } catch (_: Exception) { "" }
        }
        outThread.start()
        errThread.start()
        val finished = try {
            proc.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }
        if (!finished) {
            try {
                proc.destroyForcibly()
            } catch (_: Exception) {}
            stderr = if (stderr.isNotBlank()) "$stderr\nКоманда превысила таймаут (${timeoutSeconds}с)" else "Команда превысила таймаут (${timeoutSeconds}с)"
        }
        try {
            outThread.join(1000)
            errThread.join(1000)
        } catch (_: Exception) {}
        val exitCode = if (finished) proc.exitValue() else 124
        return Triple(stdout, stderr, exitCode)
    }
}
