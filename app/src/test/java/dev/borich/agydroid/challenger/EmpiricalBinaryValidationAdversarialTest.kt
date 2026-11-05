package dev.borich.agydroid.challenger

import dev.borich.agydroid.contract.DiskArtifactReverseEngineeringExtractor
import dev.borich.agydroid.contract.findRepoRootDir
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class EmpiricalBinaryValidationAdversarialTest {

    private lateinit var extractor: DiskArtifactReverseEngineeringExtractor
    private val realAgyBinary = File("/home/ametist1337/.local/bin/agy")

    @Before
    fun setUp() {
        extractor = DiskArtifactReverseEngineeringExtractor(findRepoRootDir())
    }

    @Test
    fun testEmpirical_ZeroByteFile() {
        val f = File.createTempFile("zero_byte", ".bin")
        try {
            assertEquals(0L, f.length())
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("0-byte file must return empty descriptors", desc.isEmpty())
            assertTrue("0-byte file must return empty continuation symbols", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_ThreeByteFile() {
        val f = File.createTempFile("three_byte", ".bin")
        try {
            f.writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte()))
            assertEquals(3L, f.length())
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("3-byte file must return empty descriptors", desc.isEmpty())
            assertTrue("3-byte file must return empty continuation symbols", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteNonElf_AllZeroes() {
        val f = File.createTempFile("sixty_four_zeroes", ".bin")
        try {
            f.writeBytes(ByteArray(64))
            assertEquals(64L, f.length())
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("64-byte all zeroes must return empty descriptors", desc.isEmpty())
            assertTrue("64-byte all zeroes must return empty continuation symbols", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteNonElf_ShellScript() {
        val f = File.createTempFile("shell_script", ".sh")
        try {
            f.writeText("#!/bin/sh\necho 'hello world this is a sixty four byte shell script!!'\n")
            assertTrue("Length must be at least 64", f.length() >= 64L)
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Shell script must return empty descriptors", desc.isEmpty())
            assertTrue("Shell script must return empty continuation symbols", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadMagic() {
        val f = File.createTempFile("corrupt_bad_magic", ".bin")
        try {
            val bytes = ByteArray(64)
            bytes[0] = 0x7F
            bytes[1] = 'E'.code.toByte()
            bytes[2] = 'L'.code.toByte()
            bytes[3] = 'A'.code.toByte() // Bad magic byte
            f.writeBytes(bytes)
            assertEquals(64L, f.length())
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("64-byte bad magic must return empty descriptors", desc.isEmpty())
            assertTrue("64-byte bad magic must return empty continuation symbols", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElfHeader_ElfMagicWithCorruptedFields() {
        val f = File.createTempFile("corrupt_elf_header", ".bin")
        try {
            // Begins with \x7FELF but remaining header bytes are zeroes (EI_CLASS=0, EI_DATA=0, EI_VERSION=0)
            val bytes = ByteArray(64)
            bytes[0] = 0x7F
            bytes[1] = 'E'.code.toByte()
            bytes[2] = 'L'.code.toByte()
            bytes[3] = 'F'.code.toByte()
            f.writeBytes(bytes)
            assertEquals(64L, f.length())
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            println("64-byte corrupt ELF header result: desc.size=${desc.size}, cont.size=${cont.size}")
            assertTrue("Corrupt ELF header (invalid class/version) must return empty descriptors", desc.isEmpty())
            assertTrue("Corrupt ELF header must return empty continuation symbols", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    private fun createElfCandidate(
        eClass: Byte = 2,
        eData: Byte = 1,
        eVersion: Byte = 1,
        size: Int = 64
    ): ByteArray {
        val bytes = ByteArray(size)
        if (size >= 4) {
            bytes[0] = 0x7F
            bytes[1] = 'E'.code.toByte()
            bytes[2] = 'L'.code.toByte()
            bytes[3] = 'F'.code.toByte()
        }
        if (size > 4) bytes[4] = eClass
        if (size > 5) bytes[5] = eData
        if (size > 6) bytes[6] = eVersion
        return bytes
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadClass_Zero() {
        val f = File.createTempFile("bad_class_0_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 0, eData = 1, eVersion = 1, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Class=0 must be rejected", desc.isEmpty())
            assertTrue("Class=0 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadClass_Three() {
        val f = File.createTempFile("bad_class_3_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 3, eData = 1, eVersion = 1, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Class=3 must be rejected", desc.isEmpty())
            assertTrue("Class=3 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadClass_255() {
        val f = File.createTempFile("bad_class_255_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 255.toByte(), eData = 1, eVersion = 1, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Class=255 must be rejected", desc.isEmpty())
            assertTrue("Class=255 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadData_Zero() {
        val f = File.createTempFile("bad_data_0_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 0, eVersion = 1, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Data=0 must be rejected", desc.isEmpty())
            assertTrue("Data=0 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadData_Three() {
        val f = File.createTempFile("bad_data_3_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 3, eVersion = 1, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Data=3 must be rejected", desc.isEmpty())
            assertTrue("Data=3 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadData_255() {
        val f = File.createTempFile("bad_data_255_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 255.toByte(), eVersion = 1, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Data=255 must be rejected", desc.isEmpty())
            assertTrue("Data=255 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadVersion_Zero() {
        val f = File.createTempFile("bad_version_0_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 1, eVersion = 0, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Version=0 must be rejected", desc.isEmpty())
            assertTrue("Version=0 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadVersion_Two() {
        val f = File.createTempFile("bad_version_2_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 1, eVersion = 2, size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Version=2 must be rejected", desc.isEmpty())
            assertTrue("Version=2 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyFourByteCorruptElf_BadVersion_255() {
        val f = File.createTempFile("bad_version_255_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 1, eVersion = 255.toByte(), size = 64))
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("Version=255 must be rejected", desc.isEmpty())
            assertTrue("Version=255 must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_SixtyThreeByteFile_ValidIdentPrefix() {
        val f = File.createTempFile("sixty_three_bytes_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 1, eVersion = 1, size = 63))
            assertEquals(63L, f.length())
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("63-byte file must be rejected", desc.isEmpty())
            assertTrue("63-byte file must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_FifteenByteFile_ValidIdentPrefix() {
        val f = File.createTempFile("fifteen_bytes_", ".bin")
        try {
            f.writeBytes(createElfCandidate(eClass = 2, eData = 1, eVersion = 1, size = 15))
            assertEquals(15L, f.length())
            val desc = extractor.extractDescriptors(f)
            val cont = extractor.verifyContinuationSymbols(f)
            assertTrue("15-byte file must be rejected", desc.isEmpty())
            assertTrue("15-byte file must return empty continuation", cont.isEmpty())
        } finally {
            f.delete()
        }
    }

    @Test
    fun testEmpirical_DirectoryInsteadOfFile() {
        val dir = File.createTempFile("temp_dir", "")
        dir.delete()
        dir.mkdir()
        try {
            assertTrue(dir.isDirectory)
            val desc = extractor.extractDescriptors(dir)
            val cont = extractor.verifyContinuationSymbols(dir)
            assertTrue("Directory must return empty descriptors", desc.isEmpty())
            assertTrue("Directory must return empty continuation", cont.isEmpty())
        } finally {
            dir.delete()
        }
    }

    @Test
    fun testEmpirical_NonExistentFile() {
        val f = File("/tmp/non_existent_file_agydroid_test_${System.currentTimeMillis()}.bin")
        assertFalse(f.exists())
        val desc = extractor.extractDescriptors(f)
        val cont = extractor.verifyContinuationSymbols(f)
        assertTrue("Non-existent file must return empty descriptors", desc.isEmpty())
        assertTrue("Non-existent file must return empty continuation", cont.isEmpty())
    }

    @Test
    fun testEmpirical_RealAgyBinary() {
        assertTrue("Real agy binary must exist", realAgyBinary.exists())
        val desc = extractor.extractDescriptors(realAgyBinary)
        val cont = extractor.verifyContinuationSymbols(realAgyBinary)
        println("Real agy binary result: desc.size=${desc.size}, cont.size=${cont.size}")
        assertEquals("Real agy must return 376 descriptors", 376, desc.size)
        assertEquals("Real agy must return 23 continuation symbols", 23, cont.size)
    }
}
