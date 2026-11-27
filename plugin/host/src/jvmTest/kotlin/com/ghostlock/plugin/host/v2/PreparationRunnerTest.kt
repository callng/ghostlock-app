package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.*
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

class PreparationRunnerTest {
    @Test
    fun `successful preparation publishes configuration artifact and selection in one commit`() = runBlocking {
        val fixture = preparationFixture("preparation-success")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val type = fixture.profileType()
        val sourceConfiguration = data.configurations.observe(type).first().single()
        val sourceArtifact = data.artifacts.observe("kernel.ko").first().single()
        val entry = data.preparations.entries().single()

        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(sourceConfiguration.ref), listOf(sourceArtifact.ref), 12, 0, "success"),
        )
        assertFailsWith<PluginDataBusyException> { data.close() }
        val terminals = listOf(async { session.await() }, async { session.await() }).awaitAll()
        assertTrue(terminals[0] === terminals[1])
        val terminal = assertIs<PreparationTerminal.Succeeded>(terminals[0])
        assertEquals(1, terminal.configurations.size)
        assertEquals(1, terminal.artifacts.size)
        assertEquals("prepared-12", terminal.report?.javaClass?.getMethod("getMessage")?.invoke(terminal.report))

        val preparedConfiguration = data.configurations.observe(type).first().single {
            it.ref == terminal.configurations.single()
        }
        assertEquals(ConfigurationOrigin.Preparation(entry.extension), preparedConfiguration.origin)
        assertEquals(12, fixture.cpu(data.configurations.load(preparedConfiguration.ref)))
        val preparedArtifact = data.artifacts.observe("prepared.kernel").first().single()
        assertEquals(ArtifactOrigin.Preparation(entry.extension), preparedArtifact.origin)
        assertEquals(terminal.artifacts.single(), preparedArtifact.ref)
        assertEquals("prepared-12", data.artifacts.open(preparedArtifact.ref).use(::readPreparationBytes).decodeToString())
        val selected = data.configurations.selection(fixture.selectionKey())
        assertEquals(1, selected.revision)
        assertEquals(preparedConfiguration.ref, selected.ref)

        assertFailsWith<PluginDataBusyException> { data.close() }
        session.close()
        data.close()
        fixture.runtime.close()
        assertEquals(1, Files.list(fixture.root.resolve("plugin-state/plugin-data-v2/catalog/commits")).use { paths ->
            paths.filter { Files.readString(it).contains("selection-update") }.count()
        })

        val reopenedRuntime = requireNotNull(
            fixture.manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime,
        )
        val reopened = PreparationFixture(
            fixture.root,
            fixture.manager,
            reopenedRuntime,
            PreparationEvents(reopenedRuntime),
        )
        val reopenedData = reopenedRuntime.openDataRuntime(NoPreparationIo)
        val replayedConfiguration = reopenedData.configurations.observe(reopened.profileType()).first().single {
            it.ref == preparedConfiguration.ref
        }
        assertEquals(ConfigurationOrigin.Preparation(entry.extension), replayedConfiguration.origin)
        assertEquals(preparedArtifact.ref, reopenedData.artifacts.observe("prepared.kernel").first().single().ref)
        assertEquals(preparedConfiguration.ref, reopenedData.configurations.selection(reopened.selectionKey()).ref)
        reopenedData.close()
        reopenedRuntime.close()
    }

    @Test
    fun `failed tool and cleanup failure both publish nothing`() = runBlocking {
        val fixture = preparationFixture("preparation-failure")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val type = fixture.profileType()
        val packageConfiguration = data.configurations.observe(type).first().single()
        val packageArtifact = data.artifacts.observe("kernel.ko").first().single()

        val failed = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(packageConfiguration.ref), listOf(packageArtifact.ref), 20, null, "failed"),
        )
        assertEquals(PreparationCompletion.FAILED, assertIs<PreparationTerminal.NotPublished>(failed.await()).completion)
        failed.close()
        assertTrue(data.configurations.observe(type).first().none { it.origin is ConfigurationOrigin.Preparation })
        assertTrue(data.artifacts.observe("prepared.kernel").first().isEmpty())

        fixture.events.set("failPreparationToolClose", true)
        val cleanupFailure = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(packageConfiguration.ref), listOf(packageArtifact.ref), 21, null, "success"),
        )
        assertEquals(
            PreparationCompletion.UNKNOWN,
            assertIs<PreparationTerminal.NotPublished>(cleanupFailure.await()).completion,
        )
        cleanupFailure.close()
        assertTrue(data.configurations.observe(type).first().none { it.origin is ConfigurationOrigin.Preparation })
        assertTrue(data.artifacts.observe("prepared.kernel").first().isEmpty())

        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `concurrent stop is delivered once and late success is not published`() = runBlocking {
        val fixture = preparationFixture("preparation-stop")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val type = fixture.profileType()
        val source = data.configurations.observe(type).first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref), emptyList(), 30, null, "block-success"),
        )
        assertTrue(fixture.events.awaitPreparation())
        assertFailsWith<PluginDataBusyException> { data.close() }
        val callers = Executors.newFixedThreadPool(8)
        try {
            val stops = (1..32).map { callers.submit { session.requestStop() } }
            stops.forEach { it.get(5, TimeUnit.SECONDS) }
        } finally {
            callers.shutdownNow()
        }
        assertEquals(PreparationCompletion.CANCELLED, assertIs<PreparationTerminal.NotPublished>(session.await()).completion)
        assertEquals(1, fixture.events.preparationStopCount())
        assertEquals(1, fixture.events.preparationExecuteCount())
        assertTrue(data.configurations.observe(type).first().none { it.origin is ConfigurationOrigin.Preparation })
        assertFailsWith<PluginDataBusyException> { data.close() }
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `active session close invalidates the result and remains retryable after terminal`() = runBlocking {
        val fixture = preparationFixture("preparation-active-close")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val source = data.configurations.observe(fixture.profileType()).first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref), emptyList(), 31, null, "block-success"),
        )
        assertTrue(fixture.events.awaitPreparation())

        assertFailsWith<PluginDataBusyException> { session.close() }
        assertEquals(PreparationCompletion.CANCELLED, assertIs<PreparationTerminal.NotPublished>(session.await()).completion)
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `public preparation state cannot be cast back to mutable state`() = runBlocking {
        val fixture = preparationFixture("preparation-readonly-state")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val source = data.configurations.observe(fixture.profileType()).first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref), emptyList(), 32, null, "success"),
        )

        assertFalse(session.state is MutableStateFlow<*>)
        assertIs<PreparationTerminal.Succeeded>(session.await())
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `selection revision race rejects the whole preparation batch`() = runBlocking {
        val fixture = preparationFixture("preparation-revision")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val type = fixture.profileType()
        val source = data.configurations.observe(type).first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref), emptyList(), 40, 0, "block-success"),
        )
        assertTrue(fixture.events.awaitPreparation())
        assertIs<SelectResult.Selected>(data.configurations.select(fixture.selectionKey(), 0, source.ref))
        fixture.events.releasePreparation()
        assertEquals(PreparationCompletion.UNKNOWN, assertIs<PreparationTerminal.NotPublished>(session.await()).completion)
        assertTrue(data.configurations.observe(type).first().none { it.origin is ConfigurationOrigin.Preparation })
        assertTrue(data.artifacts.observe("prepared.kernel").first().isEmpty())
        assertEquals(source.ref, data.configurations.selection(fixture.selectionKey()).ref)
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `input mismatch fails before tool or preparation service construction`() {
        val fixture = preparationFixture("preparation-freeze")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val type = fixture.profileType()
        val source = runBlocking { data.configurations.observe(type).first().single() }
        val drifted = source.ref.copy(payloadDigest = "00".repeat(32))

        assertFailsWith<IllegalArgumentException> {
            data.preparations.start(
                entry.extension,
                fixture.request(entry, listOf(drifted), emptyList(), 50, null, "success"),
            )
        }
        assertEquals(0, fixture.events.preparationExecuteCount())
        assertTrue(fixture.events.values().none { it.startsWith("service-") })
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `required malformed preparation tool rejects data runtime admission`() {
        val root = createTempDirectory("preparation-admission")
        val archive = h2FixtureArchive(root, requiredBrokenPreparationTool = true)
        val manager = PluginManager(root, PREPARATION_HOST)
        manager.installExternal(archive.archive)
        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        assertFailsWith<IllegalArgumentException> { runtime.openDataRuntime(NoPreparationIo) }
        runtime.close()
    }

    @Test
    fun `optional malformed preparation tool removes its whole H4 module fragment`() {
        val root = createTempDirectory("preparation-optional-admission")
        val archive = h2FixtureArchive(root, optionalBrokenPreparationTool = true)
        val manager = PluginManager(root, PREPARATION_HOST)
        manager.installExternal(archive.archive)
        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        val data = runtime.openDataRuntime(NoPreparationIo)
        val optionalPoints = listOf(
            "ghostlock.configurationType",
            "ghostlock.configurationResource",
            "ghostlock.configurationImporter",
            "ghostlock.preparationTool",
        )

        optionalPoints.forEach { point ->
            assertTrue(
                runtime.extensions.coreContributions(point).none { it.owner.module.id == "consumerB" },
                "optional H4 contribution remained at $point",
            )
        }
        assertTrue(data.failures().any { it.module.id == "consumerB" && it.subject == "h4-fragment" })
        assertEquals(1, data.preparations.entries().size)
        data.close()
        runtime.close()
    }

    @Test
    fun `forged or incomplete output descriptors publish nothing`() = runBlocking {
        listOf(
            "forged-configuration" to null,
            "missing-artifact" to null,
            "unsealed-artifact" to null,
            "closed-unsealed-artifact" to null,
            "wrong-report" to null,
            "duplicate-selection" to 0L,
        ).forEach { (mode, expectedRevision) ->
            val fixture = preparationFixture("preparation-output-$mode")
            val data = fixture.runtime.openDataRuntime(NoPreparationIo)
            val entry = data.preparations.entries().single()
            val type = fixture.profileType()
            val source = data.configurations.observe(type).first().single()
            val session = data.preparations.start(
                entry.extension,
                fixture.request(entry, listOf(source.ref), emptyList(), 60, expectedRevision, mode),
            )

            assertEquals(
                PreparationCompletion.UNKNOWN,
                assertIs<PreparationTerminal.NotPublished>(session.await()).completion,
            )
            assertTrue(data.configurations.observe(type).first().none {
                it.origin is ConfigurationOrigin.Preparation
            })
            assertTrue(data.artifacts.observe("prepared.kernel").first().isEmpty())
            session.close()
            data.close()
            fixture.runtime.close()
        }
    }

    @Test
    fun `invalid exception text and repeated throwable still converge to one terminal`() = runBlocking {
        listOf("throw-empty", "throw-control", "throw-message-getter").forEach { mode ->
            val fixture = preparationFixture("preparation-terminal-$mode")
            val data = fixture.runtime.openDataRuntime(NoPreparationIo)
            val entry = data.preparations.entries().single()
            val source = data.configurations.observe(fixture.profileType()).first().single()
            val session = data.preparations.start(
                entry.extension,
                fixture.request(entry, listOf(source.ref), emptyList(), 70, null, mode),
            )

            val terminal = assertIs<PreparationTerminal.NotPublished>(session.await())
            assertEquals(PreparationCompletion.UNKNOWN, terminal.completion)
            assertTrue(terminal.message.isNotBlank())
            assertFalse(terminal.message.any(Char::isISOControl))
            session.close()
            data.close()
            fixture.runtime.close()
        }

        val fixture = preparationFixture("preparation-terminal-shared")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val source = data.configurations.observe(fixture.profileType()).first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref), emptyList(), 71, null, "block-shared-fail"),
        )
        assertTrue(fixture.events.awaitPreparation())
        session.requestStop()
        assertEquals(PreparationCompletion.UNKNOWN, assertIs<PreparationTerminal.NotPublished>(session.await()).completion)
        val cause = assertNotNull(data.failures().last { it.subject.startsWith("preparation:") }.cause)
        assertEquals("shared preparation failure", cause.message)
        assertTrue(cause.suppressed.none { it === cause })
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `stop failure remains primary while later cleanup failures are suppressed`() = runBlocking {
        val fixture = preparationFixture("preparation-failure-order")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        fixture.events.set("failServiceClose", true)
        val entry = data.preparations.entries().single()
        val source = data.configurations.observe(fixture.profileType()).first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref), emptyList(), 72, null, "block-stop-tool-fail"),
        )
        assertTrue(fixture.events.awaitPreparation())

        session.requestStop()
        assertEquals(PreparationCompletion.UNKNOWN, assertIs<PreparationTerminal.NotPublished>(session.await()).completion)
        val cause = assertNotNull(data.failures().last { it.subject.startsWith("preparation:") }.cause)
        assertEquals("preparation stop failure", cause.message)
        assertEquals("preparation tool close failure", cause.suppressed[0].message)
        assertTrue(cause.suppressed[1].message.orEmpty().contains("scoped services failed to close"))
        fixture.events.set("failServiceClose", false)
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `cleanup continues in fixed order and any layer failure prevents publication`() = runBlocking {
        val hooks = TestPreparationHooks(failCleanupStages = setOf("context", "input-snapshots"))
        val fixture = preparationFixture("preparation-cleanup-order")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo, hooks)
        fixture.events.set("failPreparationToolClose", true)
        fixture.events.set("failServiceClose", true)
        val entry = data.preparations.entries().single()
        val sourceConfiguration = data.configurations.observe(fixture.profileType()).first().single()
        val sourceArtifact = data.artifacts.observe("kernel.ko").first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(
                entry,
                listOf(sourceConfiguration.ref),
                listOf(sourceArtifact.ref),
                73,
                null,
                "leak-context",
            ),
        )

        assertEquals(PreparationCompletion.UNKNOWN, assertIs<PreparationTerminal.NotPublished>(session.await()).completion)
        assertEquals(listOf("context", "tool", "scope", "input-snapshots", "staging"), hooks.cleanupEvents)
        val pluginEvents = fixture.events.values()
        assertTrue(pluginEvents.indexOf("preparation-tool-close") < pluginEvents.indexOfFirst { it.startsWith("service-") })
        val cause = assertNotNull(data.failures().last { it.subject.startsWith("preparation:") }.cause)
        assertEquals("cleanup context failure", cause.message)
        assertTrue(cause.suppressed.any { it.message == "preparation tool close failure" })
        assertTrue(cause.suppressed.any { it.message.orEmpty().contains("scoped services failed to close") })
        assertTrue(cause.suppressed.any { it.message == "cleanup input-snapshots failure" })
        assertTrue(data.configurations.observe(fixture.profileType()).first().none {
            it.origin is ConfigurationOrigin.Preparation
        })
        assertTrue(data.artifacts.observe("prepared.kernel").first().isEmpty())
        fixture.events.set("failPreparationToolClose", false)
        fixture.events.set("failServiceClose", false)
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `stop before construction does not create tool or preparation services`() = runBlocking {
        val hooks = TestPreparationHooks(blockBeforeConstruction = true)
        val fixture = preparationFixture("preparation-stop-before-construction")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo, hooks)
        val entry = data.preparations.entries().single()
        val source = data.configurations.observe(fixture.profileType()).first().single()
        val session = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref), emptyList(), 74, null, "success"),
        )
        assertTrue(hooks.awaitBeforeConstruction())

        session.requestStop()
        hooks.releaseBeforeConstruction()
        assertEquals(PreparationCompletion.CANCELLED, assertIs<PreparationTerminal.NotPublished>(session.await()).completion)
        assertEquals(0, fixture.events.preparationExecuteCount())
        assertTrue(fixture.events.values().none { it == "preparation-tool-close" || it.startsWith("service-") })
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `duplicate preparation inputs deduplicate exact values and reject drift`() = runBlocking {
        val fixture = preparationFixture("preparation-duplicate-input")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        val entry = data.preparations.entries().single()
        val source = data.configurations.observe(fixture.profileType()).first().single()
        val exact = data.preparations.start(
            entry.extension,
            fixture.request(entry, listOf(source.ref, source.ref), emptyList(), 75, null, "success"),
        )
        assertIs<PreparationTerminal.Succeeded>(exact.await())
        exact.close()

        val drifted = source.ref.copy(payloadDigest = "00".repeat(32))
        assertFailsWith<IllegalArgumentException> {
            data.preparations.start(
                entry.extension,
                fixture.request(entry, listOf(source.ref, drifted), emptyList(), 76, null, "success"),
            )
        }
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `publication fault seams preserve precommit zero visibility and postcommit success`() = runBlocking {
        val beforeHooks = TestPreparationHooks(failBeforeCommit = true)
        val beforeFixture = preparationFixture("preparation-before-commit")
        val beforeData = beforeFixture.runtime.openDataRuntime(NoPreparationIo, beforeHooks)
        val beforeEntry = beforeData.preparations.entries().single()
        val beforeSource = beforeData.configurations.observe(beforeFixture.profileType()).first().single()
        val beforeSession = beforeData.preparations.start(
            beforeEntry.extension,
            beforeFixture.request(beforeEntry, listOf(beforeSource.ref), emptyList(), 77, 0, "success"),
        )
        assertEquals(
            PreparationCompletion.UNKNOWN,
            assertIs<PreparationTerminal.NotPublished>(beforeSession.await()).completion,
        )
        assertTrue(beforeData.configurations.observe(beforeFixture.profileType()).first().none {
            it.origin is ConfigurationOrigin.Preparation
        })
        beforeSession.close()
        beforeData.close()
        beforeFixture.runtime.close()
        val beforeReopenedRuntime = requireNotNull(
            beforeFixture.manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime,
        )
        val beforeReopened = PreparationFixture(
            beforeFixture.root,
            beforeFixture.manager,
            beforeReopenedRuntime,
            PreparationEvents(beforeReopenedRuntime),
        )
        val beforeReopenedData = beforeReopenedRuntime.openDataRuntime(NoPreparationIo)
        assertTrue(beforeReopenedData.configurations.observe(beforeReopened.profileType()).first().none {
            it.origin is ConfigurationOrigin.Preparation
        })
        beforeReopenedData.close()
        beforeReopenedRuntime.close()

        val postHooks = TestPreparationHooks(failAfterCommit = true)
        val postFixture = preparationFixture("preparation-after-commit")
        val postData = postFixture.runtime.openDataRuntime(NoPreparationIo, postHooks)
        val postEntry = postData.preparations.entries().single()
        val postSource = postData.configurations.observe(postFixture.profileType()).first().single()
        val postSession = postData.preparations.start(
            postEntry.extension,
            postFixture.request(postEntry, listOf(postSource.ref), emptyList(), 78, 0, "success"),
        )
        val published = assertIs<PreparationTerminal.Succeeded>(postSession.await())
        postSession.close()
        postData.close()
        postFixture.runtime.close()

        val reopenedRuntime = requireNotNull(
            postFixture.manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime,
        )
        val reopened = PreparationFixture(
            postFixture.root,
            postFixture.manager,
            reopenedRuntime,
            PreparationEvents(reopenedRuntime),
        )
        val reopenedData = reopenedRuntime.openDataRuntime(NoPreparationIo)
        assertEquals(1, reopenedData.configurations.observe(reopened.profileType()).first().count {
            it.ref in published.configurations
        })
        assertEquals(0, reopened.events.preparationExecuteCount())
        reopenedData.close()
        reopenedRuntime.close()
    }

    @Test
    fun `interrupted data runtime close completes and preserves interrupt status`() {
        val fixture = preparationFixture("preparation-interrupted-close")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        Thread.currentThread().interrupt()
        try {
            data.close()
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        fixture.runtime.close()
    }

    @Test
    fun `reopen removes abandoned preparation staging and invisible objects`() {
        val fixture = preparationFixture("preparation-recovery")
        val data = fixture.runtime.openDataRuntime(NoPreparationIo)
        data.close()
        fixture.runtime.close()
        val dataRoot = fixture.root.resolve("plugin-state/plugin-data-v2")
        val abandoned = dataRoot.resolve("staging/abandoned")
        Files.createDirectory(abandoned)
        Files.writeString(abandoned.resolve("artifact.blob"), "partial")
        val orphan = dataRoot.resolve("objects/configuration/${"ab".repeat(32)}.json")
        Files.writeString(orphan, "{}")

        val reopened = requireNotNull(
            fixture.manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime,
        )
        val reopenedData = reopened.openDataRuntime(NoPreparationIo)
        assertTrue(Files.notExists(abandoned))
        assertTrue(Files.notExists(orphan))
        reopenedData.close()
        reopened.close()
    }
}

private data class PreparationFixture(
    val root: java.nio.file.Path,
    val manager: PluginManager,
    val runtime: PluginRuntimeSet,
    val events: PreparationEvents,
) {
    @Suppress("UNCHECKED_CAST")
    fun profileType(): ConfigurationType<Any> {
        val type = runtime.modules.loader(H2_PLUGIN_ID, "main").loadClass("dev.ghostlock.h2fixture.ProfileType")
        return type.getConstructor(PluginContext::class.java)
            .newInstance(runtime.pluginContext(H2_PLUGIN_ID, "main")) as ConfigurationType<Any>
    }

    fun cpu(profile: Any): Int = profile.javaClass.getMethod("getCpu").invoke(profile) as Int

    fun selectionKey() = ConfigurationSelectionKey(
        StableExtensionRef(H2_PLUGIN_ID, "main", "ghostlock.backend", "backend"),
        "profile",
    )

    fun request(
        entry: PreparationEntry,
        configurations: List<ConfigurationRef<*>>,
        artifacts: List<ArtifactRef>,
        outputCpu: Int,
        expectedRevision: Long?,
        mode: String,
    ): PreparationRequest {
        val constructor = entry.requestClass.java.constructors.single { it.parameterCount == 5 }
        return constructor.newInstance(configurations, artifacts, outputCpu, expectedRevision, mode) as PreparationRequest
    }
}

private class PreparationEvents(runtime: PluginRuntimeSet) {
    private val type = runtime.modules.loader(H2_PLUGIN_ID, "main").loadClass("dev.ghostlock.h2fixture.RuntimeEvents")
    private val instance = type.getField("INSTANCE").get(null)

    fun awaitPreparation(): Boolean = type.getMethod("awaitPreparation").invoke(instance) as Boolean
    fun releasePreparation() = type.getMethod("releasePreparation").invoke(instance)
    fun preparationStopCount(): Int =
        (type.getMethod("getPreparationStopCount").invoke(instance) as AtomicInteger).get()
    fun preparationExecuteCount(): Int =
        (type.getMethod("getPreparationExecuteCount").invoke(instance) as AtomicInteger).get()

    fun set(property: String, value: Boolean) {
        type.getMethod("set${property.replaceFirstChar(Char::uppercase)}", Boolean::class.javaPrimitiveType)
            .invoke(instance, value)
    }

    @Suppress("UNCHECKED_CAST")
    fun values(): List<String> = (type.getMethod("getEvents").invoke(instance) as List<String>).toList()
}

private fun preparationFixture(prefix: String): PreparationFixture {
    val root = createTempDirectory(prefix)
    val archive = h2FixtureArchive(root)
    val manager = PluginManager(root, PREPARATION_HOST)
    manager.installExternal(archive.archive)
    val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
    manager.markReady(runtime.pluginSet)
    return PreparationFixture(root, manager, runtime, PreparationEvents(runtime))
}

private class TestPreparationHooks(
    private val failCleanupStages: Set<String> = emptySet(),
    private val blockBeforeConstruction: Boolean = false,
    private val failBeforeCommit: Boolean = false,
    private val failAfterCommit: Boolean = false,
) : PreparationRuntimeHooks {
    val cleanupEvents = CopyOnWriteArrayList<String>()
    private val beforeConstruction = CountDownLatch(1)
    private val continueConstruction = CountDownLatch(1)

    override fun beforeToolConstruction() {
        if (!blockBeforeConstruction) return
        beforeConstruction.countDown()
        check(continueConstruction.await(5, TimeUnit.SECONDS)) { "construction release timed out" }
    }

    override fun cleanup(stage: String) {
        cleanupEvents += stage
        if (stage in failCleanupStages) error("cleanup $stage failure")
    }

    override fun afterObjectsFinalizedBeforeCommit() {
        if (failBeforeCommit) error("before commit fault")
    }

    override fun afterCommitPublishedBeforeReturn() {
        if (failAfterCommit) error("after commit fault")
    }

    fun awaitBeforeConstruction(): Boolean = beforeConstruction.await(5, TimeUnit.SECONDS)
    fun releaseBeforeConstruction() = continueConstruction.countDown()
}

private object NoPreparationIo : PluginDataIo {
    override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? = null
    override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
}

private fun readPreparationBytes(reader: ArtifactReader): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64)
    while (true) {
        val count = reader.read(buffer, 0, buffer.size)
        if (count < 0) return output.toByteArray()
        output.write(buffer, 0, count)
    }
}

private val PREPARATION_HOST = HostCompatibility(
    platform = com.ghostlock.plugin.core.v2.PlatformModel.DESKTOP_LINUX,
    architecture = com.ghostlock.plugin.core.v2.ArchitectureModel.X86_64,
    platformVersion = null,
    hostApiMajor = 2,
    hostApiMinor = 0,
)
