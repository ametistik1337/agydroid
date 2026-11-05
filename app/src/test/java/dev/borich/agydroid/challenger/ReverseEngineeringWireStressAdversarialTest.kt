package dev.borich.agydroid.challenger

import dev.borich.agydroid.contract.ProtobufWireUtil
import dev.borich.agydroid.contract.findRepoRootDir
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Adversarial Challenger Gate Verification Suite for Requirement R1:
 * Protobuf Wire Parsing, Boundary Resilience, and ELF Binary Rejection.
 * Invoked by challenger_m5_it2_1.
 */
class ReverseEngineeringWireStressAdversarialTest {

    private lateinit var repoRootDir: File
    private lateinit var reScript: File
    private lateinit var descDir: File

    @Before
    fun setUp() {
        repoRootDir = findRepoRootDir()
        reScript = File(repoRootDir, "tools/re_agy.py")
        descDir = File(repoRootDir, "docs/agy_reversed/descriptors")
    }

    @Test
    fun testWireVarint_AdversarialBoundaries() {
        // Truncated / unterminated MSB varints
        for (len in listOf(1, 2, 5, 10, 30)) {
            val badData = ByteArray(len) { 0x80.toByte() }
            val res = ProtobufWireUtil.parseVarint(badData)
            assertNull("Unterminated varint of length $len must return null", res)
        }

        // Empty byte array
        assertNull("Empty array must return null", ProtobufWireUtil.parseVarint(ByteArray(0)))

        // Single byte varints
        val singleByte = byteArrayOf(0x01)
        val res1 = ProtobufWireUtil.parseVarint(singleByte)
        assertNotNull(res1)
        assertEquals(1L, res1!!.first)
        assertEquals(1, res1.second)

        // Multi-byte valid varint (e.g. 300 = 0xAC 0x02)
        val multiByte = byteArrayOf(0xAC.toByte(), 0x02.toByte())
        val res300 = ProtobufWireUtil.parseVarint(multiByte)
        assertNotNull(res300)
        assertEquals(300L, res300!!.first)
        assertEquals(2, res300.second)
    }

    @Test
    fun testPythonWireStressHarness_PassesAllAdversarialSuites() {
        val harnessScript = File(repoRootDir, "tools/wire_stress_test.py")
        assertTrue("Harness script must exist at ${harnessScript.absolutePath}", harnessScript.exists())

        val process = ProcessBuilder("python3", harnessScript.absolutePath)
            .directory(repoRootDir)
            .redirectErrorStream(true)
            .start()

        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()

        println(output)
        assertEquals("Wire stress test harness must exit with code 0\nOutput:\n$output", 0, exitCode)
        assertTrue("Output must report 45 PASSED", output.contains("45 PASSED"))
        assertTrue("Output must report 0 FAILED", output.contains("0 FAILED"))
    }

    @Test
    fun testRejection_CorruptBinaryRaisesRuntimeErrorOnTools() {
        val tempDummy = File.createTempFile("dummy_corrupt", ".bin")
        tempDummy.writeText("THIS IS A CORRUPT DUMMY BINARY NOT GO ELF")
        tempDummy.deleteOnExit()

        val tempOut = File.createTempFile("dummy_out", "")
        tempOut.delete()
        tempOut.mkdirs()
        try {
            val process = ProcessBuilder(
                "python3",
                reScript.absolutePath,
                "--binary",
                tempDummy.absolutePath,
                "--out-dir",
                tempOut.absolutePath,
                "--action",
                "tools"
            )
                .directory(repoRootDir)
                .redirectErrorStream(true)
                .start()

            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()

            assertNotEquals("Corrupt binary on --action tools must fail with non-zero exit code", 0, exitCode)
            assertTrue(
                "Must reject with RuntimeError. Actual output:\n$output",
                output.contains("RuntimeError: Failed to extract ToJsonSchemaString shapes from binary")
            )
        } finally {
            tempDummy.delete()
            tempOut.deleteRecursively()
        }
    }

    @Test
    fun testRejection_SystemBinaryWithoutShapesRaisesRuntimeError() {
        val systemBin = File("/bin/true")
        if (!systemBin.exists()) return

        val tempOut = File.createTempFile("sys_out", "")
        tempOut.delete()
        tempOut.mkdirs()
        try {
            val process = ProcessBuilder(
                "python3",
                reScript.absolutePath,
                "--binary",
                systemBin.absolutePath,
                "--out-dir",
                tempOut.absolutePath,
                "--action",
                "tools"
            )
                .directory(repoRootDir)
                .redirectErrorStream(true)
                .start()

            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()

            assertNotEquals("System binary without shapes must fail with non-zero exit code", 0, exitCode)
            assertTrue(
                "Must raise RuntimeError when Go tool shapes are missing. Actual output:\n$output",
                output.contains("RuntimeError: Failed to extract ToJsonSchemaString shapes from binary")
            )
        } finally {
            tempOut.deleteRecursively()
        }
    }

    @Test
    fun testDescriptorSyntaxIntegrity_AllKeyFilesAndEntireDirectory() {
        assertTrue("Descriptors directory must exist", descDir.exists())

        // 1. Key target files
        val keyFiles = mapOf(
            "cloudcode.proto" to "syntax = \"proto3\";",
            "net/proto2/proto/descriptor.proto" to "syntax = \"proto2\";",
            "learning/genai/api/interactions/proto/user_steps.proto" to "syntax = \"editions\";",
            "cortex.proto" to "syntax = \"proto3\";"
        )

        for ((relPath, expectedSyntax) in keyFiles) {
            val file = File(descDir, relPath)
            assertTrue("File $relPath must exist", file.exists())
            val firstLine = file.useLines { it.firstOrNull() }?.trim() ?: ""
            assertEquals("File $relPath must have clean syntax line", expectedSyntax, firstLine)
        }

        // 2. All 376 descriptors in manifest
        val manifestFile = File(repoRootDir, "docs/agy_reversed/descriptors_manifest.json")
        assertTrue("Manifest must exist", manifestFile.exists())
        val manifestJson = com.google.gson.JsonParser.parseString(manifestFile.readText()).asJsonArray
        assertEquals("Manifest must contain exactly 376 descriptors", 376, manifestJson.size())

        // 3. Scan all on-disk .proto files
        val protoFiles = descDir.walkTopDown().filter { it.extension == "proto" }.toList()
        assertTrue("Must have at least 376 .proto files", protoFiles.size >= 376)

        for (proto in protoFiles) {
            val firstLine = proto.useLines { it.firstOrNull() }?.trim() ?: ""
            assertTrue(
                "Proto file ${proto.relativeTo(descDir)} has malformed syntax header: '$firstLine'",
                firstLine.startsWith("syntax = \"proto2\";") ||
                        firstLine.startsWith("syntax = \"proto3\";") ||
                        firstLine.startsWith("syntax = \"editions\";")
            )
        }
    }
}
