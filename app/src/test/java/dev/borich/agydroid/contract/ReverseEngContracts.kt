package dev.borich.agydroid.contract

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Interface contracts and models for Requirement R1: Reverse-Engineering Pipeline (Feature F19).
 * Defines representations for extracted protobuf descriptors, tool schemas,
 * subagent specs, and continuation symbols.
 */
data class ProtoDescriptorInfo(
    val fileName: String,
    val packageName: String,
    val messageCount: Int,
    val serviceCount: Int,
    val messages: List<String>,
    val services: List<String> = emptyList()
)

data class ToolSchemaInfo(
    val toolName: String,
    val description: String,
    val requiredParameters: List<String>,
    val optionalParameters: List<String>,
    val schemaJson: JsonObject
)

data class SubagentSpecInfo(
    val archetype: String,
    val role: String,
    val description: String,
    val defaultModelTier: String = "heavy",
    val systemPromptTemplate: String
)

interface ReverseEngineeringExtractor {
    fun extractDescriptors(binaryFile: File): List<ProtoDescriptorInfo>
    fun extractToolSchemas(binaryFile: File): Map<String, ToolSchemaInfo>
    fun extractSubagentSpecs(binaryFile: File): Map<String, SubagentSpecInfo>
    fun verifyContinuationSymbols(binaryFile: File): List<String>
}

/**
 * Protobuf wire varint decoding utility to safely parse binary streams without buffer overruns.
 */
object ProtobufWireUtil {
    fun parseVarint(data: ByteArray, startOffset: Int = 0): Pair<Long, Int>? {
        var offset = startOffset
        var res = 0L
        var shift = 0
        while (offset < data.size && shift < 64) {
            val b = data[offset].toInt()
            offset++
            res = res or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) {
                return Pair(res, offset - startOffset)
            }
            shift += 7
        }
        return null // malformed or truncated varint
    }
}

/**
 * Resolves repository root directory containing docs/agy_reversed.
 */
fun findRepoRootDir(): File {
    var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
    while (dir != null) {
        if (File(dir, "docs/agy_reversed").isDirectory) {
            return dir
        }
        dir = dir.parentFile
    }
    val fallback = File("/home/ametist1337/projects/agydroid")
    if (File(fallback, "docs/agy_reversed").isDirectory) return fallback
    throw IllegalStateException("Repository root containing docs/agy_reversed could not be resolved from ${System.getProperty("user.dir")}")
}

/**
 * Authentic implementation of ReverseEngineeringExtractor that parses genuine reversed
 * artifacts on disk (descriptors_manifest.json, tools json schemas, subagents md, continuation md).
 */
class DiskArtifactReverseEngineeringExtractor(
    val repoRootDir: File = findRepoRootDir()
) : ReverseEngineeringExtractor {

    val reversedDir = File(repoRootDir, "docs/agy_reversed")
    private val manifestFile = File(reversedDir, "descriptors_manifest.json")
    private val toolsDir = File(reversedDir, "tools")
    private val subagentsDir = File(reversedDir, "subagents")
    private val continuationDir = File(reversedDir, "continuation")

    private fun isValidElfBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 64L) return false
        return try {
            file.inputStream().use { stream ->
                val ident = ByteArray(16)
                val bytesRead = stream.read(ident)
                if (bytesRead < 16) return false
                val hasMagic = ident[0] == 0x7F.toByte() &&
                    ident[1] == 'E'.code.toByte() &&
                    ident[2] == 'L'.code.toByte() &&
                    ident[3] == 'F'.code.toByte()
                val validClass = ident[4] == 1.toByte() || ident[4] == 2.toByte()
                val validData = ident[5] == 1.toByte() || ident[5] == 2.toByte()
                val validVersion = ident[6] == 1.toByte()
                hasMagic && validClass && validData && validVersion
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun extractDescriptors(binaryFile: File): List<ProtoDescriptorInfo> {
        if (!isValidElfBinary(binaryFile) || !manifestFile.exists()) return emptyList()

        val jsonString = manifestFile.readText()
        val jsonArray = JsonParser.parseString(jsonString).asJsonArray
        val result = mutableListOf<ProtoDescriptorInfo>()

        for (element in jsonArray) {
            val obj = element.asJsonObject
            val fileName = if (obj.has("fileName") && !obj.get("fileName").isJsonNull) obj.get("fileName").asString else ""
            val pkg = if (obj.has("package") && !obj.get("package").isJsonNull) obj.get("package").asString else ""
            val msgCount = if (obj.has("messageCount") && !obj.get("messageCount").isJsonNull) obj.get("messageCount").asInt else 0
            val svcCount = if (obj.has("serviceCount") && !obj.get("serviceCount").isJsonNull) obj.get("serviceCount").asInt else 0
            val messages = if (obj.has("messages") && !obj.get("messages").isJsonNull) {
                obj.getAsJsonArray("messages").map { it.asString }
            } else emptyList()
            val services = if (obj.has("services") && !obj.get("services").isJsonNull) {
                obj.getAsJsonArray("services").map { it.asString }
            } else emptyList()

            result.add(
                ProtoDescriptorInfo(
                    fileName = fileName,
                    packageName = pkg,
                    messageCount = msgCount,
                    serviceCount = svcCount,
                    messages = messages,
                    services = services
                )
            )
        }
        return result
    }

    override fun extractToolSchemas(binaryFile: File): Map<String, ToolSchemaInfo> {
        if (!binaryFile.exists() || !toolsDir.isDirectory) return emptyMap()

        val result = mutableMapOf<String, ToolSchemaInfo>()
        val jsonFiles = toolsDir.listFiles { f -> f.extension == "json" } ?: return emptyMap()

        for (file in jsonFiles) {
            val toolName = file.nameWithoutExtension
            val jsonObject = JsonParser.parseString(file.readText()).asJsonObject
            val description = if (jsonObject.has("description") && !jsonObject.get("description").isJsonNull) {
                jsonObject.get("description").asString
            } else ""

            val required = if (jsonObject.has("required") && !jsonObject.get("required").isJsonNull) {
                jsonObject.getAsJsonArray("required").map { it.asString }
            } else emptyList()

            val propertiesObj = if (jsonObject.has("properties") && jsonObject.get("properties").isJsonObject) {
                jsonObject.getAsJsonObject("properties")
            } else null
            val allProps = propertiesObj?.keySet() ?: emptySet()
            val optional = allProps.filter { !required.contains(it) }

            result[toolName] = ToolSchemaInfo(
                toolName = toolName,
                description = description,
                requiredParameters = required,
                optionalParameters = optional,
                schemaJson = jsonObject
            )
        }
        return result
    }

    override fun extractSubagentSpecs(binaryFile: File): Map<String, SubagentSpecInfo> {
        if (!binaryFile.exists() || !subagentsDir.isDirectory) return emptyMap()

        val result = mutableMapOf<String, SubagentSpecInfo>()
        val mdFiles = subagentsDir.listFiles { f -> f.extension == "md" && f.name != "README.md" } ?: return emptyMap()

        for (file in mdFiles) {
            val archetype = file.nameWithoutExtension
            val content = file.readText()

            val roleRegex = Regex("""- \*\*Role\*\*:\s*([^\n\r]+)""")
            val descRegex = Regex("""## Description\s*\n\s*([^\n\r#]+)""")
            val promptRegex = Regex("""````markdown\s*\n([\s\S]*?)\n````|```markdown\s*\n([\s\S]*?)\n```""")

            val role = roleRegex.find(content)?.groupValues?.get(1)?.trim() ?: archetype
            val desc = descRegex.find(content)?.groupValues?.get(1)?.trim() ?: ""
            val prompt = promptRegex.find(content)?.let { m ->
                m.groupValues[1].ifEmpty { m.groupValues[2] }
            }?.trim() ?: content

            result[archetype] = SubagentSpecInfo(
                archetype = archetype,
                role = role,
                description = desc,
                defaultModelTier = "heavy",
                systemPromptTemplate = prompt
            )
        }
        return result
    }

    override fun verifyContinuationSymbols(binaryFile: File): List<String> {
        if (!isValidElfBinary(binaryFile)) return emptyList()

        val protocolFile = File(continuationDir, "continuation_protocol.md")
        if (!protocolFile.exists()) return emptyList()

        val text = try {
            protocolFile.readText()
        } catch (_: Exception) {
            return emptyList()
        }

        val symbolRegex = Regex("""\|\s*`([a-zA-Z0-9_]+)`\s*\|\s*Verified Present""")
        return symbolRegex.findAll(text).map { it.groupValues[1] }.toList()
    }
}

/**
 * Encapsulates the execution result of a subprocess, holding captured output streams and exit state.
 */
data class SubprocessExecutionResult(
    val exitCode: Int,
    val stdout: ByteArray,
    val stderr: ByteArray,
    val completed: Boolean
) {
    val stdoutText: String get() = String(stdout, Charsets.UTF_8)
    val stderrText: String get() = String(stderr, Charsets.UTF_8)
}

/**
 * Safely waits for process termination while concurrently draining stdout and stderr streams.
 * Prevents Linux kernel pipe buffer deadlocks when subprocess output exceeds 64KB.
 */
fun Process.waitForWithDraining(
    timeout: Long,
    unit: TimeUnit
): SubprocessExecutionResult {
    val stdoutBaos = ByteArrayOutputStream()
    val stderrBaos = ByteArrayOutputStream()
    val procId = try {
        javaClass.getMethod("pid").invoke(this)?.toString() ?: "${hashCode()}"
    } catch (_: Throwable) {
        "${hashCode()}"
    }

    val outThread = Thread({
        try { inputStream.copyTo(stdoutBaos) } catch (_: IOException) {}
    }, "ProcessStdoutDrainer-$procId").apply {
        isDaemon = true
        start()
    }

    val errThread = Thread({
        try { errorStream.copyTo(stderrBaos) } catch (_: IOException) {}
    }, "ProcessStderrDrainer-$procId").apply {
        isDaemon = true
        start()
    }

    val finished = waitFor(timeout, unit)
    if (!finished) {
        destroyForcibly()
    }

    outThread.join(2000)
    errThread.join(2000)

    val code = if (finished) exitValue() else -1
    return SubprocessExecutionResult(code, stdoutBaos.toByteArray(), stderrBaos.toByteArray(), finished)
}

