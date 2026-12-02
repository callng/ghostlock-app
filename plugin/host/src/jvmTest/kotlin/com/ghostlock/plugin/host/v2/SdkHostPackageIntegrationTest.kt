package com.ghostlock.plugin.host.v2

import dev.ghostlock.hostfixture.HostFixtureProfile
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationValue
import com.ghostlock.plugin.api.v2.PluginLogEvent
import com.ghostlock.plugin.api.v2.PluginLogSink
import com.ghostlock.plugin.api.v2.PluginMessages
import com.ghostlock.plugin.api.v2.RequestSlotId
import com.ghostlock.plugin.api.v2.SelectedSourceInput
import com.ghostlock.plugin.api.v2.TargetFingerprint
import com.ghostlock.plugin.api.v2.ArtifactWriter
import com.ghostlock.plugin.ui.v2.PluginNavigation
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SdkHostPackageIntegrationTest {
    @Test
    fun `format two package runs source commit selected slot decode and dispatch through Host`() = runBlocking {
        val root = createTempDirectory("sdk-host-package-integration")
        val archive = packageArchive(root.resolve("fixture.glplugin.zip"))
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternal(archive)
        val events = mutableListOf<PluginLogEvent>()
        val build = manager.buildRuntime(
            JvmModuleClassLoaderFactory(),
            PluginRuntimeEnvironment(
                messages = object : PluginMessages {
                    override val locale = MutableStateFlow("en")
                    override fun message(key: String, arguments: Map<String, com.ghostlock.plugin.api.v2.PluginValue>) = key
                },
                logs = PluginLogSink(events::add),
            ),
        )
        val runtime = assertNotNull(build.runtime, build.minimalHostReason)
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val coordinator = runtime.runCoordinator(data, root.resolve("runs"))
        val uiHost = runtime.openUiHost(data, object : PluginNavigation {
            override fun open(route: String) = Unit
            override fun back() = false
        })
        val consumerRef = uiHost.entries().single().exactRef
        val consumer = uiHost.openConsumer(consumerRef)
        val slotId = RequestSlotId("profile")
        val sourceEntry = uiHost.sourceEntries(consumer, slotId, ExecutionDomain.HOST).single()
        assertEquals("fixture-provider", sourceEntry.exactRef.extensionId)
        val target = TargetFingerprint("fixture", "target-a")
        val source = uiHost.openSource(consumer, slotId, sourceEntry.exactRef, ExecutionDomain.HOST, target)

        val publication = assertIs<SourcePublicationResult.ConfigurationPublished>(
            uiHost.completeSource(source) { true },
        )
        val selected = assertIs<SelectedSourceInput.Configuration>(assertNotNull(publication.completedInput))
        assertEquals(slotId, publication.slot)
        assertTrue(events.any {
            it.stableCode() == "FIXTURE_REPOSITORY_CREATE" &&
                it.technicalDetail().contains("target=$target") &&
                it.technicalDetail().contains("fixture-provider")
        })
        source.close()
        assertTrue(events.any { it.stableCode() == "FIXTURE_SOURCE_CLOSED" })

        val wrongKind = uiHost.useExistingInput(
            consumer,
            slotId,
            ExecutionDomain.HOST,
            SelectedSourceInput.Artifact(com.ghostlock.plugin.api.v2.ArtifactRef("x", "wrong", "0".repeat(64))),
        )
        assertEquals("EXISTING_ARTIFACT_SLOT_MISMATCH", (wrongKind as SourcePublicationResult.Rejected).code)
        assertTrue(events.none { it.stableCode() == "FIXTURE_RUN" })

        val request = consumer.request(mapOf(slotId to selected))
        val requestRef = request.javaClass.getMethod("getProfile").invoke(request)
        assertEquals(selected.ref, requestRef)
        val snapshot = coordinator.freezeConsumer(
            uiHost,
            consumer,
            mapOf(slotId to selected),
            ExecutionDomain.HOST,
        )
        assertEquals(PluginRunKind.CONSUMER_ROOT, snapshot.kind)
        assertEquals(1, snapshot.configurations.size)
        assertEquals(selected.ref, snapshot.configurations.single().snapshot.ref)
        assertFailsWith<IllegalArgumentException> {
            runBlocking {
                coordinator.freezeConsumer(
                    uiHost,
                    consumer,
                    mapOf(RequestSlotId("unknown") to selected),
                    ExecutionDomain.HOST,
                )
            }
        }
        assertTrue(events.none { it.stableCode() == "FIXTURE_RUN" })

        val terminal = coordinator.start(snapshot).await()
        assertEquals(PluginRunVerdict.COMPLETED, terminal.verdict)
        assertEquals(
            OperationOutcome.Completed(OperationValue.StringValue("ran:loaded-profile"), com.ghostlock.plugin.api.v2.ExternalEffectState.NONE),
            terminal.primaryOutcome,
        )
        val codes = events.map(PluginLogEvent::stableCode)
        assertTrue(codes.indexOf("FIXTURE_RUN_DECODED") >= 0)
        assertTrue(codes.indexOf("FIXTURE_RUN_DECODED") < codes.indexOf("FIXTURE_RUN"))
        assertTrue(terminal.cleanupFacts.all { it.succeeded })

        consumer.close()
        uiHost.close()
        data.close()
        runtime.close()
        assertTrue(events.any { it.stableCode() == "FIXTURE_CONSUMER_UI_CLOSED" })
        assertTrue(events.any { it.stableCode() == "FIXTURE_REPOSITORY_CLOSED" })
        assertTrue(events.any { it.stableCode() == "FIXTURE_DECODER_CLOSED" })
        assertTrue(events.any { it.stableCode() == "FIXTURE_RUN_CLOSED" })
        assertEquals(installed.identity.pluginId, "dev.ghostlock.hostfixture")
    }

    private fun packageArchive(path: Path): Path {
        val codeRoot = Path.of(requireNotNull(System.getProperty("ghostlock.host.fixture.jar")))
        val codeBytes = Files.readAllBytes(codeRoot)
        val operationFragment = resourceText("META-INF/ghostlock/operations/dev.ghostlock.hostfixture_main_attack.json")
            .trim()
        val manifest = """
            {"format":{"major":2,"minor":0},
             "plugin":{"id":"dev.ghostlock.hostfixture","versionCode":1,"versionName":"Host fixture"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},
             "hostApi":{"major":2,"minMinor":0},
             "files":[{"path":"fixture.jar","sha256":"${sha256(codeBytes)}"}],
             "main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":["fixture.jar"],
               "extensionPoints":[],"extensions":[
                 {"point":"ghostlock.consumer","id":"fixture-consumer","properties":{
                   "rootOperation":{"surfaceId":{"pluginId":"dev.ghostlock.hostfixture","localId":"attack"},"operationId":"run"},
                   "operationSurfaceIds":[{"pluginId":"dev.ghostlock.hostfixture","localId":"attack"}],
                   "inputAssemblerClass":"dev.ghostlock.hostfixture.HostFixtureConsumerAssembler",
                   "optionsFactoryClass":"dev.ghostlock.hostfixture.HostFixtureConsumerUiFactory"}},
                 {"point":"ghostlock.configurationSource","id":"fixture-provider",
                   "implementationClass":"dev.ghostlock.hostfixture.HostFixtureSourceFactory","properties":{
                     "outputKind":"CONFIGURATION","configurationTypeId":{"ownerPluginId":"dev.ghostlock.hostfixture","localId":"profile"},"domains":["HOST"]}},
                 {"point":"ghostlock.configurationRepository","id":"profile",
                   "implementationClass":"dev.ghostlock.hostfixture.HostFixtureRepositoryFactory","properties":{
                     "documentClass":"dev.ghostlock.hostfixture.HostFixtureProfile"}},
                 $operationFragment
               ],"services":[{"interfaceClass":"dev.ghostlock.hostfixture.HostFixtureOperations",
                 "implementationClass":"dev.ghostlock.hostfixture.HostFixtureRunService","scope":"RUN_SESSION"}],
               "stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.encodeToByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("fixture.jar"))
            zip.write(codeBytes)
            zip.closeEntry()
        }
        return path
    }

    private fun resourceText(name: String): String = resourceBytes(name).decodeToString()

    private fun resourceBytes(name: String): ByteArray =
        requireNotNull(HostFixtureProfile::class.java.classLoader.getResourceAsStream(name)) { "missing KSP resource $name" }
            .use { it.readBytes() }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
