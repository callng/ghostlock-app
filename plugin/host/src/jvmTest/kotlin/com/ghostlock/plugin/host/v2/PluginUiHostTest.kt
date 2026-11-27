package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ArtifactManager
import com.ghostlock.plugin.api.v2.ArtifactDeleteResult
import com.ghostlock.plugin.api.v2.ArtifactRecord
import com.ghostlock.plugin.api.v2.ArtifactReader
import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ArtifactSnapshot
import com.ghostlock.plugin.api.v2.ConfigurationExchangeEntry
import com.ghostlock.plugin.api.v2.ConfigurationImportOutcome
import com.ghostlock.plugin.api.v2.ConfigurationManager
import com.ghostlock.plugin.api.v2.ConfigurationRecord
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationSelection
import com.ghostlock.plugin.api.v2.ConfigurationSelectionKey
import com.ghostlock.plugin.api.v2.ConfigurationSnapshot
import com.ghostlock.plugin.api.v2.ConfigurationType
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import com.ghostlock.plugin.api.v2.DeleteResult
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.ExportResult
import com.ghostlock.plugin.api.v2.SelectResult
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginArchitecture
import com.ghostlock.plugin.api.v2.ServiceKey
import com.ghostlock.plugin.core.v2.ArchitectureModel
import com.ghostlock.plugin.core.v2.PlatformModel
import com.ghostlock.plugin.testkit.v2.ComposeFixtureHost
import com.ghostlock.plugin.ui.v2.BackendRunDraft
import com.ghostlock.plugin.ui.v2.PluginNavigation
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class PluginUiHostTest {
    @Test
    fun `backend and custom entries open exact typed sessions and backend embeds provider UI`() {
        val fixture = uiFixture("ui-host-open")
        val events = UiEvents(fixture.runtime).apply { reset() }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val entries = host.entries()

        assertEquals(listOf(PluginUiRole.BACKEND, PluginUiRole.CUSTOM), entries.map(PluginUiEntry::role))
        assertEquals(listOf("backend", "custom"), entries.map { it.exactRef.extensionId })
        assertEquals(emptyList(), host.failures())

        val backend = assertIs<BackendPluginUiSession>(host.open(entries[0].exactRef))
        val custom = assertIs<CustomPluginUiSession>(host.open(entries[1].exactRef))
        assertTrue(
            "backend-context:${System.identityHashCode(NoConfigurations)}:" +
                "${System.identityHashCode(NoArtifacts)}:${System.identityHashCode(NoNavigation)}" in events.values(),
        )
        val backendDraft = runBlocking { backend.buildRunDraft() }
        assertEquals(7, backendDraft.typedInput.javaClass.getMethod("getCpu").invoke(backendDraft.typedInput))
        assertEquals("script-1", runBlocking { custom.buildRunDraft() }.script.id)

        val backendComposition = ComposeFixtureHost()
        val customComposition = ComposeFixtureHost()
        backendComposition.setContent { host.Content(backend) }
        customComposition.setContent { host.Content(custom) }
        assertTrue(events.values().any { it.startsWith("backend-content:") })
        assertTrue("provider-content" in events.values())
        assertTrue(events.values().any { it.startsWith("custom-content:") })
        val backendServiceIds = events.values().filter { it.startsWith("backend-content:") }
            .map { it.substringAfterLast(':') }
        val customServiceIds = events.values().filter { it.startsWith("custom-content:") }
            .map { it.substringAfterLast(':') }
        assertEquals(1, backendServiceIds.toSet().size)
        assertTrue(customServiceIds.single() !in backendServiceIds)
        assertFailsWith<PluginUiBusyException> { backend.close() }
        assertFailsWith<PluginUiBusyException> { host.close() }
        assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }

        backendComposition.close()
        customComposition.close()
        backend.close()
        custom.close()
        host.close()
        fixture.runtime.close()

        val recorded = events.values()
        assertTrue(recorded.indexOf("provider-dispose") < recorded.indexOf("backend-session-close"))
        val backendDispose = recorded.indexOfFirst { it.startsWith("backend-dispose:") }
        val firstServiceClose = recorded.indexOfFirst { it.startsWith("service-") }
        assertTrue(backendDispose in 0 until firstServiceClose)
        val closedServiceIds = recorded.filter { it.startsWith("service-") }.map { it.substringAfter('-') }
        assertEquals((backendServiceIds + customServiceIds).sorted(), closedServiceIds.sorted())
        assertEquals(closedServiceIds.size, closedServiceIds.toSet().size)
    }

    @Test
    fun `drifted exact refs are rejected before factory construction`() {
        val fixture = uiFixture("ui-host-exact")
        val events = UiEvents(fixture.runtime).apply { reset() }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val backend = host.entries().first { it.role == PluginUiRole.BACKEND }.exactRef

        listOf(
            backend.copy(extensionPointId = "ghostlock.customExecutor"),
            backend.copy(extensionId = "missing"),
            backend.copy(moduleId = "consumerA"),
            backend.copy(plugin = backend.plugin.copy(id = "dev.ghostlock.other")),
            backend.copy(plugin = backend.plugin.copy(versionCode = backend.plugin.versionCode + 1)),
            backend.copy(
                plugin = backend.plugin.copy(
                    target = backend.plugin.target.copy(architecture = PluginArchitecture.ARM64),
                ),
            ),
            backend.copy(plugin = backend.plugin.copy(semanticContentRoot = "ff".repeat(32))),
        ).forEach { drifted ->
            assertFailsWith<IllegalStateException> { host.open(drifted) }
        }
        assertFalse(events.values().any { it.startsWith("backend-create:") })
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `optional invalid UI factory is isolated while required invalid factory rejects Host`() {
        listOf(
            "interface" to uiFixture("ui-host-optional-interface", optionalBrokenUiFactory = true),
            "constructor" to uiFixture("ui-host-optional-constructor", optionalWrongUiConstructor = true),
            "owner" to uiFixture("ui-host-optional-owner", optionalMisownedUiFactory = true),
        ).forEach { (_, optional) ->
            val optionalHost = optional.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
            assertEquals(listOf(PluginUiRole.BACKEND), optionalHost.entries().map(PluginUiEntry::role))
            assertEquals(1, optionalHost.failures().size)
            optionalHost.close()
            optional.runtime.close()
        }

        listOf(
            uiFixture("ui-host-required-interface", requiredBrokenUiFactory = true),
            uiFixture("ui-host-required-constructor", requiredWrongUiConstructor = true),
            uiFixture("ui-host-required-owner", requiredMisownedUiFactory = true),
        ).forEach { required ->
            assertFailsWith<PluginFailure> {
                required.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
            }
            required.runtime.close()
        }
    }

    @Test
    fun `session creation failure closes acquired scope and suppresses its cleanup failure`() {
        val fixture = uiFixture("ui-host-create-failure")
        val events = UiEvents(fixture.runtime).apply {
            reset()
            set("failSessionCreate", true)
            set("failServiceClose", true)
        }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val backend = host.entries().first { it.role == PluginUiRole.BACKEND }
        val failure = assertFailsWith<IllegalStateException> { host.open(backend.exactRef) }
        assertEquals("session create failure", failure.message)
        assertEquals(1, failure.suppressed.size)
        assertIs<PluginRuntimeCloseException>(failure.suppressed.single())
        assertTrue(events.values().any { it.startsWith("service-") })
        events.set("failSessionCreate", false)
        events.set("failServiceClose", false)
        host.open(host.entries().first { it.role == PluginUiRole.CUSTOM }.exactRef).close()
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `in flight draft makes session Host and runtime close refuse without waiting`() {
        val fixture = uiFixture("ui-host-draft-race")
        val events = UiEvents(fixture.runtime).apply {
            reset()
            resetDraftBarrier()
        }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val session = assertIs<BackendPluginUiSession>(
            host.open(host.entries().first { it.role == PluginUiRole.BACKEND }.exactRef),
        )
        val executor = Executors.newSingleThreadExecutor()
        try {
            val draft = executor.submit<BackendRunDraft> { runBlocking { session.buildRunDraft() } }
            assertTrue(events.awaitDraft())
            assertFailsWith<PluginUiBusyException> { session.close() }
            assertFailsWith<PluginUiBusyException> { host.close() }
            assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
            events.releaseDraft()
            val completed = draft.get(5, TimeUnit.SECONDS)
            assertEquals(7, completed.typedInput.javaClass.getMethod("getCpu").invoke(completed.typedInput))
        } finally {
            executor.shutdownNow()
        }
        session.close()
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `CLOSING session keeps Host and runtime owners live until both cleanup steps finish`() {
        val fixture = uiFixture("ui-host-closing-race")
        val events = UiEvents(fixture.runtime).apply {
            reset()
            resetUiSessionCloseBarrier()
        }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val session = assertIs<BackendPluginUiSession>(
            host.open(host.entries().first { it.role == PluginUiRole.BACKEND }.exactRef),
        )
        ComposeFixtureHost().use { composition ->
            composition.setContent { host.Content(session) }
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val close = executor.submit { session.close() }
            assertTrue(events.awaitUiSessionClose())
            assertFailsWith<PluginUiBusyException> { session.close() }
            assertFailsWith<PluginUiBusyException> { host.close() }
            assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
            assertFalse(events.values().any { it.startsWith("service-") })
            events.releaseUiSessionClose()
            close.get(5, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
        assertTrue(events.values().any { it.startsWith("service-") })
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `session remains CLOSING after cleanup until parent Host unregister completes`() {
        val fixture = uiFixture("ui-session-unregister")
        val events = UiEvents(fixture.runtime).apply { reset() }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val session = assertIs<BackendPluginUiSession>(
            host.open(host.entries().first { it.role == PluginUiRole.BACKEND }.exactRef),
        )
        val executor = Executors.newSingleThreadExecutor()
        try {
            synchronized(host) {
                val close = executor.submit { session.close() }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while ("backend-session-close" !in events.values() && System.nanoTime() < deadline) {
                    Thread.yield()
                }
                assertTrue("backend-session-close" in events.values())
                assertFalse(close.isDone)
                assertFailsWith<PluginUiBusyException> { session.close() }
                assertFailsWith<PluginUiBusyException> { host.close() }
                assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
            }
            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
        session.close()
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `plugin DisposableEffect retains its live UI service until Composition disposal finishes`() {
        val fixture = uiFixture("ui-host-dispose-race")
        val events = UiEvents(fixture.runtime).apply {
            reset()
            resetUiDisposeBarrier()
        }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val session = assertIs<BackendPluginUiSession>(
            host.open(host.entries().first { it.role == PluginUiRole.BACKEND }.exactRef),
        )
        val composition = ComposeFixtureHost()
        composition.setContent { host.Content(session) }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val dispose = executor.submit { composition.close() }
            assertTrue(events.awaitUiDispose())
            assertFailsWith<PluginUiBusyException> { session.close() }
            assertFalse(events.values().any { it.startsWith("service-") })
            events.releaseUiDispose()
            dispose.get(5, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
        session.close()
        assertTrue(events.values().any { it.startsWith("backend-dispose:") })
        assertTrue(events.values().any { it.startsWith("service-") })
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `cancelled draft releases its lease and leaves the session open`() {
        val fixture = uiFixture("ui-host-draft-cancel")
        val events = UiEvents(fixture.runtime).apply {
            reset()
            resetDraftCancellation()
        }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val session = assertIs<BackendPluginUiSession>(
            host.open(host.entries().first { it.role == PluginUiRole.BACKEND }.exactRef),
        )
        runBlocking {
            val draft = launch(Dispatchers.Default) { session.buildRunDraft() }
            assertTrue(events.awaitDraft())
            draft.cancelAndJoin()
        }
        session.close()
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `content and draft failures leave session open and later cleanup failures are independent`() {
        val fixture = uiFixture("ui-host-failures")
        val events = UiEvents(fixture.runtime).apply { reset() }
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val session = assertIs<BackendPluginUiSession>(
            host.open(host.entries().first { it.role == PluginUiRole.BACKEND }.exactRef),
        )

        events.set("failContent", true)
        val composition = ComposeFixtureHost()
        assertFailsWith<IllegalStateException> { composition.setContent { host.Content(session) } }
        composition.close()
        events.set("failContent", false)

        events.set("failDraft", true)
        assertFailsWith<IllegalStateException> { runBlocking { session.buildRunDraft() } }
        events.set("failDraft", false)
        val recoveredDraft = runBlocking { session.buildRunDraft() }
        assertEquals(7, recoveredDraft.typedInput.javaClass
            .getMethod("getCpu").invoke(recoveredDraft.typedInput))

        ComposeFixtureHost().use { healthy ->
            healthy.setContent { host.Content(session) }
        }
        events.set("failUiSessionClose", true)
        events.set("failServiceClose", true)
        val closeFailure = assertFailsWith<IllegalStateException> { session.close() }
        assertEquals("backend session close failure", closeFailure.message)
        assertEquals(1, closeFailure.suppressed.size)
        assertIs<PluginRuntimeCloseException>(closeFailure.suppressed.single())
        host.close()
        fixture.runtime.close()
    }

    @Test
    fun `multiple Hosts and sessions require explicit reverse owner shutdown`() {
        val fixture = uiFixture("ui-host-multiple")
        val first = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val second = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val firstSession = first.open(first.entries().first().exactRef)
        val secondSession = second.open(second.entries().last().exactRef)

        assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
        secondSession.close()
        second.close()
        assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
        firstSession.close()
        first.close()
        fixture.runtime.close()
    }

    @Test
    fun `runtime CLOSING refuses concurrent close and new UI Host without holding its owner lock`() {
        val fixture = uiFixture("ui-runtime-closing")
        val events = UiEvents(fixture.runtime).apply {
            reset()
            resetServiceCloseBarrier()
        }
        @Suppress("UNCHECKED_CAST")
        val serviceType = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
            .loadClass("dev.ghostlock.h2fixture.HostScopedService") as Class<Any>
        fixture.runtime.pluginContext(H2_PLUGIN_ID, "main").services.service(ServiceKey(serviceType))
        val executor = Executors.newSingleThreadExecutor()
        try {
            val close = executor.submit { fixture.runtime.close() }
            assertTrue(events.awaitServiceClose())
            assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
            assertFailsWith<IllegalStateException> {
                fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
            }
            events.releaseServiceClose()
            close.get(5, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
        fixture.runtime.close()
    }

    @Test
    fun `UI Host remains CLOSING until runtime unregister completes`() {
        val fixture = uiFixture("ui-host-unregister")
        val host = fixture.runtime.openUiHost(NoConfigurations, NoArtifacts, NoNavigation)
        val executor = Executors.newSingleThreadExecutor()
        try {
            synchronized(fixture.runtime) {
                val close = executor.submit { host.close() }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (runCatching { host.entries() }.isSuccess && System.nanoTime() < deadline) {
                    Thread.yield()
                }
                assertFailsWith<IllegalStateException> { host.entries() }
                assertFailsWith<PluginUiBusyException> { host.close() }
                assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
                assertFalse(close.isDone)
            }
            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
        fixture.runtime.close()
    }

    private fun uiFixture(
        prefix: String,
        requiredBrokenUiFactory: Boolean = false,
        optionalBrokenUiFactory: Boolean = false,
        requiredWrongUiConstructor: Boolean = false,
        optionalWrongUiConstructor: Boolean = false,
        requiredMisownedUiFactory: Boolean = false,
        optionalMisownedUiFactory: Boolean = false,
    ): UiFixture {
        val root = createTempDirectory(prefix)
        val archive = h2FixtureArchive(
            root,
            requiredBrokenUiFactory = requiredBrokenUiFactory,
            optionalBrokenUiFactory = optionalBrokenUiFactory,
            requiredWrongUiConstructor = requiredWrongUiConstructor,
            optionalWrongUiConstructor = optionalWrongUiConstructor,
            requiredMisownedUiFactory = requiredMisownedUiFactory,
            optionalMisownedUiFactory = optionalMisownedUiFactory,
        )
        val manager = PluginManager(root, DESKTOP_HOST)
        manager.installExternal(archive.archive)
        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        manager.markReady(runtime.pluginSet)
        return UiFixture(root, manager, runtime)
    }
}

private class UiEvents(runtime: PluginRuntimeSet) {
    private val type = runtime.modules.loader(H2_PLUGIN_ID, "main")
        .loadClass("dev.ghostlock.h2fixture.RuntimeEvents")
    private val instance = type.getField("INSTANCE").get(null)

    fun reset() = call("resetUi")
    fun resetDraftBarrier() = call("resetDraftBarrier")
    fun resetDraftCancellation() = call("resetDraftCancellation")
    fun awaitDraft(): Boolean = call("awaitDraft") as Boolean
    fun releaseDraft() = call("releaseDraft")
    fun resetUiSessionCloseBarrier() = call("resetUiSessionCloseBarrier")
    fun awaitUiSessionClose(): Boolean = call("awaitUiSessionClose") as Boolean
    fun releaseUiSessionClose() = call("releaseUiSessionClose")
    fun resetUiDisposeBarrier() = call("resetUiDisposeBarrier")
    fun awaitUiDispose(): Boolean = call("awaitUiDispose") as Boolean
    fun releaseUiDispose() = call("releaseUiDispose")
    fun resetServiceCloseBarrier() = call("resetServiceCloseBarrier")
    fun awaitServiceClose(): Boolean = call("awaitServiceClose") as Boolean
    fun releaseServiceClose() = call("releaseServiceClose")

    fun set(property: String, value: Boolean) {
        type.getMethod("set${property.replaceFirstChar(Char::uppercase)}", Boolean::class.javaPrimitiveType)
            .invoke(instance, value)
    }

    @Suppress("UNCHECKED_CAST")
    fun values(): List<String> = (type.getMethod("getEvents").invoke(instance) as List<String>).toList()

    private fun call(method: String): Any? = type.getMethod(method).invoke(instance)
}

private data class UiFixture(
    val root: Path,
    val manager: PluginManager,
    val runtime: PluginRuntimeSet,
)

private object NoNavigation : PluginNavigation {
    override fun open(route: String) = Unit
    override fun back(): Boolean = false
}

private object NoConfigurations : ConfigurationManager {
    override fun <T : Any> observe(type: ConfigurationType<T>): Flow<List<ConfigurationRecord<T>>> = emptyFlow()
    override fun exchanges(typeId: ConfigurationTypeId): List<ConfigurationExchangeEntry> = emptyList()
    override suspend fun <T : Any> import(
        type: ConfigurationType<T>,
        importer: ExactExtensionRef,
    ): ConfigurationImportOutcome<T> = error("not used")
    override suspend fun export(ref: ConfigurationRef<*>, exporter: ExactExtensionRef): ExportResult =
        error("not used")
    override suspend fun <T : Any> load(ref: ConfigurationRef<T>): T = error("not used")
    override suspend fun <T : Any> save(
        type: ConfigurationType<T>,
        value: T,
        displayName: String,
    ): ConfigurationRef<T> = error("not used")
    override suspend fun <T : Any> fork(ref: ConfigurationRef<T>): ConfigurationRef<T> = error("not used")
    override suspend fun delete(ref: ConfigurationRef<*>): DeleteResult = error("not used")
    override suspend fun selection(key: ConfigurationSelectionKey): ConfigurationSelection = error("not used")
    override suspend fun select(
        key: ConfigurationSelectionKey,
        expectedRevision: Long,
        ref: ConfigurationRef<*>?,
    ): SelectResult = error("not used")
    override suspend fun snapshot(ref: ConfigurationRef<*>): ConfigurationSnapshot = error("not used")
}

private object NoArtifacts : ArtifactManager {
    override fun observe(kind: String): Flow<List<ArtifactRecord>> = emptyFlow()
    override suspend fun import(kind: String): ArtifactRef? = null
    override suspend fun open(ref: ArtifactRef): ArtifactReader = error("not used")
    override suspend fun export(ref: ArtifactRef): Boolean = false
    override suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot = error("not used")
    override suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult = error("not used")
}

private val DESKTOP_HOST = HostCompatibility(
    platform = PlatformModel.DESKTOP_LINUX,
    architecture = ArchitectureModel.X86_64,
    platformVersion = null,
    hostApiMajor = 2,
    hostApiMinor = 0,
)
