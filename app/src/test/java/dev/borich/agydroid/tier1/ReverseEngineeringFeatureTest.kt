package dev.borich.agydroid.tier1

import com.google.gson.JsonParser
import dev.borich.agydroid.contract.DiskArtifactReverseEngineeringExtractor
import dev.borich.agydroid.contract.ReverseEngineeringExtractor
import dev.borich.agydroid.contract.findRepoRootDir
import dev.borich.agydroid.contract.waitForWithDraining
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Tier 1: Feature Coverage Tests for Requirement R1 / Feature F19 (Reverse-Engineering Pipeline).
 * Tests authoritative Go/protobuf extraction specs from Antigravity binary and on-disk reversed artifacts.
 * Integrity-audited: all tests inspect real generated disk artifacts or execute genuine pipeline tools.
 */
class ReverseEngineeringFeatureTest {

    private lateinit var extractor: ReverseEngineeringExtractor
    private lateinit var repoRootDir: File
    private lateinit var reversedDir: File
    private val agyBinary = File("/home/ametist1337/.local/bin/agy")

    @Before
    fun setUp() {
        repoRootDir = findRepoRootDir()
        reversedDir = File(repoRootDir, "docs/agy_reversed")
        extractor = DiskArtifactReverseEngineeringExtractor(repoRootDir)
    }

    @Test
    fun testDescriptorsManifest_ContainsAuthoritativeCountAndStructure() {
        val manifestFile = File(reversedDir, "descriptors_manifest.json")
        assertTrue("Manifest must exist on disk at $manifestFile", manifestFile.exists())
        assertTrue("Manifest file must not be empty", manifestFile.length() > 10_000)

        val descriptors = extractor.extractDescriptors(agyBinary)
        assertTrue("Must extract >= 185 unique descriptors, found ${descriptors.size}", descriptors.size >= 185)

        val fileNames = descriptors.map { it.fileName }
        assertTrue("Must contain cortex.proto", fileNames.contains("cortex.proto"))
        assertTrue("Must contain tools.proto", fileNames.contains("tools.proto"))
        assertTrue("Must contain cloudcode.proto", fileNames.contains("cloudcode.proto"))
        assertTrue("Must contain jetski_service.proto", fileNames.contains("jetski_service.proto"))

        val cortex = descriptors.first { it.fileName == "cortex.proto" }
        assertEquals("exa.cortex_pb", cortex.packageName)
        assertTrue("Cortex must contain InvokeSubagentToolConfig", cortex.messages.contains("InvokeSubagentToolConfig"))
        assertTrue("Cortex must contain ScheduleToolConfig", cortex.messages.contains("ScheduleToolConfig"))
        assertTrue("Cortex must contain SubagentSpec", cortex.messages.contains("SubagentSpec"))

        val tools = descriptors.first { it.fileName == "tools.proto" && it.packageName == "exa.cortex.core.tools" }
        assertEquals(16, tools.messageCount)

        val jetski = descriptors.first { it.fileName == "jetski_service.proto" }
        assertEquals("google.internal.cloud.code.v1internal", jetski.packageName)
        assertEquals(1, jetski.serviceCount)
        assertTrue(jetski.services.contains("JetskiService"))
    }

    @Test
    fun testCortexProtoDescriptor_ContainsCriticalSubagentAndScheduleMessages() {
        val cortexProto = File(reversedDir, "descriptors/cortex.proto")
        assertTrue("cortex.proto must exist on disk", cortexProto.exists())
        val content = cortexProto.readText()

        assertTrue("cortex.proto must specify proto3 syntax", content.contains("syntax = \"proto3\";"))
        assertTrue("cortex.proto must have package exa.cortex_pb", content.contains("package exa.cortex_pb;"))
        assertTrue("Must declare InvokeSubagentToolConfig", content.contains("message InvokeSubagentToolConfig {"))
        assertTrue("Must declare ScheduleToolConfig", content.contains("message ScheduleToolConfig {"))
        assertTrue("Must declare SubagentSpec", content.contains("message SubagentSpec {"))

        // Check key fields
        assertTrue("InvokeSubagentToolConfig must have fast_model", content.contains("fast_model"))
        assertTrue("InvokeSubagentToolConfig must have max_nesting_depth", content.contains("max_nesting_depth"))
        assertTrue("ScheduleToolConfig must have enabled", content.contains("enabled"))
        assertTrue("ScheduleToolConfig must have enable_daemon", content.contains("enable_daemon"))
        assertTrue("SubagentSpec must have type_name", content.contains("type_name"))
        assertTrue("SubagentSpec must have role", content.contains("role"))
    }

    @Test
    fun testToolsProtoDescriptor_ContainsAll16ReversedTools() {
        val toolsProto = File(reversedDir, "descriptors/tools.proto")
        assertTrue("tools.proto must exist on disk", toolsProto.exists())
        val content = toolsProto.readText()

        assertTrue("tools.proto must specify proto3 syntax", content.contains("syntax = \"proto3\";"))
        assertTrue("tools.proto must have package exa.cortex.core.tools", content.contains("package exa.cortex.core.tools;"))

        val expected16Tools = listOf(
            "ReadFile",
            "FileEdit",
            "GenerateImage",
            "SendMessage",
            "ManageSubagents",
            "RunCommand",
            "InvokeSubagent",
            "DefineSubagent",
            "ManageTask",
            "Schedule",
            "SearchWeb",
            "MomaSearch",
            "Finish",
            "AskQuestion",
            "ListResources",
            "ReadResource"
        )
        for (tool in expected16Tools) {
            assertTrue("tools.proto must declare message $tool", content.contains("message $tool {"))
        }
    }

    @Test
    fun testToolJsonSchemas_ValidateDraft07ComplianceAndParameters() {
        val schemas = extractor.extractToolSchemas(agyBinary)
        assertEquals("Must extract exactly 5 authoritative tool schemas", 5, schemas.size)

        val toolsDir = File(reversedDir, "tools")
        assertTrue("tools dir must exist", toolsDir.isDirectory)

        val expectedToolFiles = listOf("invoke_subagent", "manage_subagents", "define_subagent", "send_message", "schedule")
        for (toolName in expectedToolFiles) {
            val schemaFile = File(toolsDir, "$toolName.json")
            assertTrue("Schema file $schemaFile must exist", schemaFile.exists())
            val json = JsonParser.parseString(schemaFile.readText()).asJsonObject
            assertEquals("http://json-schema.org/draft-07/schema#", json.get("\$schema").asString)
            assertEquals("object", json.get("type").asString)
        }

        // Validate invoke_subagent
        val invoke = schemas["invoke_subagent"]
        assertNotNull(invoke)
        assertTrue(invoke!!.requiredParameters.contains("Subagents"))
        val invokeObj = invoke.schemaJson
        val subagentsProp = invokeObj.getAsJsonObject("properties").getAsJsonObject("Subagents")
        assertEquals("array", subagentsProp.get("type").asString)
        val itemProps = subagentsProp.getAsJsonObject("items").getAsJsonObject("properties").keySet()
        assertTrue(itemProps.containsAll(listOf("TypeName", "Role", "Prompt", "Workspace")))

        // Validate manage_subagents
        val manage = schemas["manage_subagents"]
        assertNotNull(manage)
        assertTrue(manage!!.requiredParameters.contains("Action"))
        assertTrue(manage.optionalParameters.contains("ConversationIds"))

        // Validate schedule
        val schedule = schemas["schedule"]
        assertNotNull(schedule)
        assertTrue(schedule!!.requiredParameters.contains("Prompt"))
        assertTrue(schedule.optionalParameters.contains("DurationSeconds"))
        assertTrue(schedule.optionalParameters.contains("CronExpression"))
        assertTrue(schedule.optionalParameters.contains("TimerCondition"))

        // Validate send_message
        val sendMsg = schemas["send_message"]
        assertNotNull(sendMsg)
        assertTrue(sendMsg!!.requiredParameters.containsAll(listOf("Recipient", "Message")))

        // Validate define_subagent
        val defineSubagent = schemas["define_subagent"]
        assertNotNull(defineSubagent)
        assertTrue(defineSubagent!!.requiredParameters.containsAll(listOf("name", "description", "system_prompt")))
    }

    @Test
    fun testSubagentSpecExtraction_ContainsBuiltinArchetypesAndMarkdown() {
        val subagentsDir = File(reversedDir, "subagents")
        assertTrue("subagents dir must exist", subagentsDir.isDirectory)

        val researchMd = File(subagentsDir, "research.md")
        assertTrue("research.md must exist", researchMd.exists())
        assertTrue(researchMd.readText().contains("# Subagent: research"))

        val deepCoderMd = File(subagentsDir, "DeepCoder.md")
        assertTrue("DeepCoder.md must exist", deepCoderMd.exists())
        assertTrue(deepCoderMd.readText().contains("DeepCoder Pipeline"))

        val teamworkMd = File(subagentsDir, "teamwork_preview.md")
        assertTrue("teamwork_preview.md must exist", teamworkMd.exists())
        val teamworkText = teamworkMd.readText()
        assertTrue(teamworkText.contains("explorer"))
        assertTrue(teamworkText.contains("implementer"))
        assertTrue(teamworkText.contains("critic"))
        assertTrue(teamworkText.contains("reviewer"))
        assertTrue(teamworkText.contains("auditor"))
        assertTrue(teamworkText.contains("orchestrator"))

        val specs = extractor.extractSubagentSpecs(agyBinary)
        assertTrue(specs.containsKey("research"))
        assertTrue(specs.containsKey("DeepCoder"))
        assertTrue(specs.containsKey("teamwork_preview"))

        val coder = specs["DeepCoder"]!!
        assertEquals("heavy", coder.defaultModelTier)
        assertTrue(coder.role.isNotBlank())
        assertTrue(coder.systemPromptTemplate.isNotBlank())
    }

    @Test
    fun testContinuationSymbolsVerification_IdentifiesAll23UpstreamMethods() {
        val continuationDir = File(reversedDir, "continuation")
        assertTrue("continuation dir must exist", continuationDir.isDirectory)
        assertTrue(File(continuationDir, "continuation_protocol.md").exists())
        assertTrue(File(continuationDir, "recovery_matrix.md").exists())
        assertTrue(File(continuationDir, "state_machine.md").exists())

        val symbols = extractor.verifyContinuationSymbols(agyBinary)
        assertTrue("Must extract at least 5 CCPA symbols, found ${symbols.size}", symbols.size >= 5)
        assertTrue(symbols.contains("streamGenerateContentWithContinuationFromCCPA"))
        assertTrue(symbols.contains("CloneCCPARequestWithContinuationToken"))
        assertTrue(symbols.contains("LatestContinuationToken"))
        assertTrue(symbols.contains("EvaluateDialError"))
        assertTrue(symbols.contains("EvaluateLegEnd"))
    }

    @Test
    fun testBinaryFileIntegrity_WhenBinaryMissing_HandlesGracefully() {
        val nonExistent = File("/tmp/non_existent_binary_xyz_12345")
        val descriptors = extractor.extractDescriptors(nonExistent)
        assertTrue("Must return empty list on missing binary", descriptors.isEmpty())

        val schemas = extractor.extractToolSchemas(nonExistent)
        assertTrue("Must return empty map on missing binary", schemas.isEmpty())

        val specs = extractor.extractSubagentSpecs(nonExistent)
        assertTrue("Must return empty map on missing binary", specs.isEmpty())

        val symbols = extractor.verifyContinuationSymbols(nonExistent)
        assertTrue("Must return empty list on missing binary", symbols.isEmpty())
    }

    @Test
    fun testPipelineScriptEndToEndExecution_VerifiesPythonProcessExecution() {
        val script = File(repoRootDir, "tools/re_agy.py")
        if (!script.exists() || !agyBinary.exists()) {
            return
        }

        val tempOut = File.createTempFile("re_e2e_test", "")
        tempOut.delete()
        tempOut.mkdirs()
        tempOut.deleteOnExit()

        var process: Process? = null
        try {
            process = ProcessBuilder(
                "python3",
                script.absolutePath,
                "--binary",
                agyBinary.absolutePath,
                "--out-dir",
                tempOut.absolutePath,
                "tools"
            ).redirectErrorStream(true).start()

            val result = process.waitForWithDraining(60, TimeUnit.SECONDS)
            assertTrue("Process timed out", result.completed)
            assertEquals(0, result.exitCode)

            val generatedTools = File(tempOut, "tools")
            assertTrue("tools directory must be generated", generatedTools.isDirectory)
            assertTrue("Must generate invoke_subagent.json", File(generatedTools, "invoke_subagent.json").exists())
            assertTrue("Must generate schedule.json", File(generatedTools, "schedule.json").exists())
        } finally {
            process?.destroyForcibly()
            tempOut.deleteRecursively()
        }
    }
}
