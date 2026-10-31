package dev.borich.agydroid.daemon

import android.util.Log
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * BinaryPatcher — in-place патч antigravity-arm64 для обхода Eligibility Check.
 *
 * Патч находит два места в функции validateEligibilityWithRetry (aarch64):
 *   1. 0x8c59c30: cbnz x1, <error>  →  nop          (игнорируем ineligible_tiers)
 *   2. 0x8c59c34: cbz  x0, <success> →  b <success>  (всегда идём на success path)
 *
 * Применяется через root shell с помощью dd поблочной записи байт.
 * Идемпотентен — повторный вызов безопасен (проверяет текущее состояние байт).
 */
object BinaryPatcher {

    private const val TAG = "BinaryPatcher"

    // Строки, сигнализирующие о необходимости патча (stderr от бинаря)
    private val ELIGIBILITY_TRIGGERS = listOf(
        "Eligibility check failed",
        "Eligibility Check",
        "ineligible",
        "not eligible",
    )

    data class Patch(
        val offset: Long,          // file offset (hex)
        val original: ByteArray,   // ожидаемые оригинальные байты
        val patched: ByteArray,    // байты-замена
        val description: String
    )

    // Таблица патчей — результат реверс-анализа бинаря v1.4.8
    private val PATCHES = listOf(
        Patch(
            offset = 0x8c59c30L,
            original = byteArrayOf(0x81.toByte(), 0x15, 0x00, 0xb5.toByte()),  // cbnz x1, error
            patched  = byteArrayOf(0x1f, 0x20, 0x03, 0xd5.toByte()),           // nop
            description = "NOP cbnz x1 [skip IneligibleTiers branch]"
        ),
        Patch(
            offset = 0x8c59c34L,
            original = byteArrayOf(0x80.toByte(), 0x0c, 0x00, 0xb4.toByte()),  // cbz x0, success
            patched  = byteArrayOf(0x64, 0x00, 0x00, 0x14),                    // b success
            description = "B→success [always eligible]"
        ),
    )

    /** Возвращает true если stderr-строка означает eligibility error. */
    fun isEligibilityError(stderr: String): Boolean =
        ELIGIBILITY_TRIGGERS.any { stderr.contains(it, ignoreCase = true) }

    enum class PatchState { UNPATCHED, PATCHED, UNKNOWN, WRONG_BINARY }

    /** Проверяет текущее состояние байт бинаря (через root dd). */
    suspend fun checkState(binaryPath: String): PatchState = withContext(Dispatchers.IO) {
        try {
            var allPatched = true
            var allOriginal = true

            for (patch in PATCHES) {
                val hexBytes = readBytesAtOffset(binaryPath, patch.offset, patch.patched.size)
                    ?: return@withContext PatchState.UNKNOWN

                val isPatched = hexBytes.contentEquals(patch.patched)
                val isOriginal = hexBytes.contentEquals(patch.original)

                if (!isPatched) allPatched = false
                if (!isOriginal) allOriginal = false
                if (!isPatched && !isOriginal) return@withContext PatchState.WRONG_BINARY
            }

            when {
                allPatched  -> PatchState.PATCHED
                allOriginal -> PatchState.UNPATCHED
                else        -> PatchState.UNKNOWN
            }
        } catch (e: Exception) {
            Log.e(TAG, "checkState failed", e)
            PatchState.UNKNOWN
        }
    }

    /**
     * Применяет патчи in-place. Идемпотентен.
     * @return true если патч был применён (или уже был), false при ошибке.
     */
    suspend fun applyPatch(binaryPath: String): Boolean = withContext(Dispatchers.IO) {
        Log.i(TAG, "Applying eligibility patch to $binaryPath")
        try {
            var applied = 0
            for (patch in PATCHES) {
                val current = readBytesAtOffset(binaryPath, patch.offset, patch.patched.size)
                if (current == null) {
                    Log.e(TAG, "Cannot read bytes at 0x${patch.offset.toString(16)}")
                    return@withContext false
                }
                when {
                    current.contentEquals(patch.patched) -> {
                        Log.d(TAG, "0x${patch.offset.toString(16)}: already patched")
                        applied++
                    }
                    current.contentEquals(patch.original) -> {
                        val ok = writeBytesAtOffset(binaryPath, patch.offset, patch.patched)
                        if (!ok) {
                            Log.e(TAG, "Failed to write patch at 0x${patch.offset.toString(16)}")
                            return@withContext false
                        }
                        Log.i(TAG, "0x${patch.offset.toString(16)}: ${patch.original.hex()} → ${patch.patched.hex()} (${patch.description})")
                        applied++
                    }
                    else -> {
                        Log.w(TAG, "0x${patch.offset.toString(16)}: unexpected bytes ${current.hex()}, skipping")
                        return@withContext false
                    }
                }
            }
            applied == PATCHES.size
        } catch (e: Exception) {
            Log.e(TAG, "applyPatch failed", e)
            false
        }
    }

    // ─── helpers ─────────────────────────────────────────────────────────────

    /**
     * Читает [len] байт из файла на смещении [offset] через root dd.
     * dd if=<file> bs=1 skip=<offset> count=<len> | xxd -p
     */
    private fun readBytesAtOffset(path: String, offset: Long, len: Int): ByteArray? {
        val result = Shell.cmd(
            "dd if=$path bs=1 skip=$offset count=$len 2>/dev/null | xxd -p | tr -d '\\n'"
        ).exec()
        val hex = result.out.joinToString("").trim()
        if (hex.length != len * 2) {
            Log.w(TAG, "readBytesAtOffset: unexpected hex length ${hex.length}, expected ${len * 2}")
            return null
        }
        return hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    /**
     * Пишет [bytes] в файл на смещении [offset] через root dd + printf.
     * printf '\xAA\xBB...' | dd of=<file> bs=1 seek=<offset> count=<len> conv=notrunc
     */
    private fun writeBytesAtOffset(path: String, offset: Long, bytes: ByteArray): Boolean {
        // Строим printf-escape строку: \x81\x15\x00\xb5
        val escaped = bytes.joinToString("") { "\\x%02x".format(it.toInt() and 0xFF) }
        val result = Shell.cmd(
            "printf '$escaped' | dd of=$path bs=1 seek=$offset count=${bytes.size} conv=notrunc 2>/dev/null"
        ).exec()
        return result.isSuccess
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
