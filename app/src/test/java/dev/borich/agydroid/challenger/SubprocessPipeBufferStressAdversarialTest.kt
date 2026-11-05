package dev.borich.agydroid.challenger

import dev.borich.agydroid.contract.waitForWithDraining
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Adversarial Stress Test Suite for Process.waitForWithDraining.
 * Stress-tests Linux kernel pipe buffer draining with 512KB and 1MB payloads on stdout/stderr.
 * Ensures zero deadlocks and 100% byte integrity under high-volume streaming.
 */
class SubprocessPipeBufferStressAdversarialTest {

    @Test
    fun testEmpirical_PipeBufferStress_512KBSymmetric() {
        // 512KB on stdout and 512KB on stderr (1MB total, 16x Linux 64KB pipe capacity)
        val payloadSize = 512 * 1024 // 524,288 bytes
        val pyScript = """
            import sys
            sys.stdout.buffer.write(b'A' * $payloadSize)
            sys.stderr.buffer.write(b'B' * $payloadSize)
            sys.stdout.buffer.flush()
            sys.stderr.buffer.flush()
            sys.exit(0)
        """.trimIndent()

        val process = ProcessBuilder("python3", "-c", pyScript).start()
        val result = process.waitForWithDraining(10, TimeUnit.SECONDS)

        assertTrue("Subprocess with 512KB stdout/stderr must complete without timeout", result.completed)
        assertEquals("Subprocess must exit with code 0", 0, result.exitCode)
        assertEquals("Stdout size must be exactly 512KB", payloadSize, result.stdout.size)
        assertEquals("Stderr size must be exactly 512KB", payloadSize, result.stderr.size)
        assertTrue("Stdout content integrity check", result.stdout.all { it == 'A'.code.toByte() })
        assertTrue("Stderr content integrity check", result.stderr.all { it == 'B'.code.toByte() })
    }

    @Test
    fun testEmpirical_PipeBufferStress_1MBSymmetric() {
        // 1MB on stdout and 1MB on stderr (2MB total, 32x Linux 64KB pipe capacity)
        val payloadSize = 1024 * 1024 // 1,048,576 bytes
        val pyScript = """
            import sys
            sys.stdout.buffer.write(b'X' * $payloadSize)
            sys.stderr.buffer.write(b'Y' * $payloadSize)
            sys.stdout.buffer.flush()
            sys.stderr.buffer.flush()
            sys.exit(0)
        """.trimIndent()

        val process = ProcessBuilder("python3", "-c", pyScript).start()
        val result = process.waitForWithDraining(15, TimeUnit.SECONDS)

        assertTrue("Subprocess with 1MB stdout/stderr must complete without timeout", result.completed)
        assertEquals("Subprocess must exit with code 0", 0, result.exitCode)
        assertEquals("Stdout size must be exactly 1MB", payloadSize, result.stdout.size)
        assertEquals("Stderr size must be exactly 1MB", payloadSize, result.stderr.size)
        assertTrue("Stdout content integrity check", result.stdout.all { it == 'X'.code.toByte() })
        assertTrue("Stderr content integrity check", result.stderr.all { it == 'Y'.code.toByte() })
    }

    @Test
    fun testEmpirical_PipeBufferStress_1MBAsymmetricStdoutOnly() {
        // 1MB stdout, 0 stderr
        val payloadSize = 1024 * 1024
        val pyScript = """
            import sys
            sys.stdout.buffer.write(b'Z' * $payloadSize)
            sys.stdout.buffer.flush()
            sys.exit(0)
        """.trimIndent()

        val process = ProcessBuilder("python3", "-c", pyScript).start()
        val result = process.waitForWithDraining(15, TimeUnit.SECONDS)

        assertTrue("Subprocess with 1MB stdout only must complete without timeout", result.completed)
        assertEquals(0, result.exitCode)
        assertEquals(payloadSize, result.stdout.size)
        assertEquals(0, result.stderr.size)
        assertTrue(result.stdout.all { it == 'Z'.code.toByte() })
    }

    @Test
    fun testEmpirical_PipeBufferStress_1MBAsymmetricStderrOnly() {
        // 0 stdout, 1MB stderr
        val payloadSize = 1024 * 1024
        val pyScript = """
            import sys
            sys.stderr.buffer.write(b'W' * $payloadSize)
            sys.stderr.buffer.flush()
            sys.exit(0)
        """.trimIndent()

        val process = ProcessBuilder("python3", "-c", pyScript).start()
        val result = process.waitForWithDraining(15, TimeUnit.SECONDS)

        assertTrue("Subprocess with 1MB stderr only must complete without timeout", result.completed)
        assertEquals(0, result.exitCode)
        assertEquals(0, result.stdout.size)
        assertEquals(payloadSize, result.stderr.size)
        assertTrue(result.stderr.all { it == 'W'.code.toByte() })
    }

    @Test
    fun testEmpirical_PipeBufferStress_InterleavedBursts() {
        // 16 bursts of 64KB interleaved between stdout and stderr (1MB total)
        val pyScript = """
            import sys
            chunk = b'C' * 65536
            for _ in range(8):
                sys.stdout.buffer.write(chunk)
                sys.stdout.buffer.flush()
                sys.stderr.buffer.write(chunk)
                sys.stderr.buffer.flush()
            sys.exit(0)
        """.trimIndent()

        val process = ProcessBuilder("python3", "-c", pyScript).start()
        val result = process.waitForWithDraining(15, TimeUnit.SECONDS)

        assertTrue("Subprocess with interleaved bursts must complete without timeout", result.completed)
        assertEquals(0, result.exitCode)
        assertEquals(8 * 65536, result.stdout.size)
        assertEquals(8 * 65536, result.stderr.size)
    }
}
