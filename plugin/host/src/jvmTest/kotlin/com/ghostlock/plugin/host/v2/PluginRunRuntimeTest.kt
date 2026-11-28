package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ArtifactReader
import com.ghostlock.plugin.api.v2.ArtifactWriter
import com.ghostlock.plugin.api.v2.ConfigurationType
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.OperationValue
import com.ghostlock.plugin.api.v2.BuiltinOperationType
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PreparationRequest
import com.ghostlock.plugin.api.v2.PreparationTerminal
import com.ghostlock.plugin.core.v2.ArchitectureModel
import com.ghostlock.plugin.core.v2.PlatformModel
import com.ghostlock.plugin.ui.v2.BackendRunDraft
import com.ghostlock.plugin.ui.v2.PluginNavigation
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout

class PluginRunRuntimeTest {
    @Test
    fun `backend UI draft freezes exact closure and executes once in isolated HOST runtime`() = runBlocking {
        val fixture = runFixture("run-host")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val ui = fixture.runtime.openUiHost(data, NoRunNavigation)
        val backendRef = ui.entries().single { it.role == PluginUiRole.BACKEND }.exactRef
        val backend = assertIs<BackendPluginUiSession>(ui.open(backendRef))
        val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))

        val snapshot = coordinator.freezeBackend(ui, backend)
        assertEquals(ExecutionDomain.HOST, snapshot.executionDomain)
        assertEquals(listOf("main"), snapshot.modules.map { it.id.moduleId })
        assertTrue(snapshot.files.any { it.relativePath == "runtime/owner.jar" })
        assertFalse(snapshot.files.any { it.relativePath == "runtime/consumer-a.jar" })
        assertEquals(
            OperationValue.ObjectValue(
                mapOf(
                    "cpu" to OperationValue.SignedIntegerValue("7"),
                    "attempts" to OperationValue.SignedIntegerValue("3"),
                    "inputs" to OperationValue.Null,
                ),
            ),
            snapshot.request,
        )

        val sourceAdmission = fixture.runtime.pluginSet.plugins.single().installed.admitted
        val workspace = coordinator.materializer().materialize(snapshot)
        assertNotSame(sourceAdmission, workspace.plugins.single().admitted)
        assertEquals(
            listOf("attack"),
            workspace.plugins.single().admitted.operationSurfaces.map { it.id.localId },
        )
        val session = PluginRunRuntime.open(
            workspace,
            JvmModuleClassLoaderFactory(),
            h2Environment(),
        ).start()
        val terminal = session.await()
        val completed = assertIs<OperationOutcome.Completed<OperationValue>>(terminal.primaryOutcome)
        assertEquals(
            OperationValue.ObjectValue(mapOf("changed" to OperationValue.BooleanValue(true))),
            completed.value,
        )
        assertEquals(PluginRunVerdict.COMPLETED, terminal.verdict)
        assertEquals(1, terminal.facts.size)
        assertTrue(terminal.cleanupFacts.all { it.succeeded })
        assertFalse(java.nio.file.Files.exists(fixture.root.resolve("run-workspaces/sessions/${terminal.runId}")))

        session.close()
        backend.close()
        ui.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `wrong request class and unprovided local route fail before runtime construction`() = runBlocking {
        val fixture = runFixture("run-rejections")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val ui = fixture.runtime.openUiHost(data, NoRunNavigation)
        val backendRef = ui.entries().single { it.role == PluginUiRole.BACKEND }.exactRef
        val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))

        assertFailsWith<IllegalArgumentException> {
            coordinator.freezeBackend(
                backendRef,
                BackendRunDraft("wrong", emptyList(), emptyList(), ExecutionDomain.HOST),
            )
        }

        val sourceClass = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
            .loadClass("dev.ghostlock.h2fixture.AttackRequest")
        val request = sourceClass.constructors.single { it.parameterCount == 3 }.newInstance(4, 20, null)
        assertFailsWith<IllegalArgumentException> {
            coordinator.freezeBackend(
                backendRef,
                BackendRunDraft(request, emptyList(), emptyList(), ExecutionDomain.SHIZUKU_SHELL),
            )
        }
        val hostSnapshot = coordinator.freezeBackend(
            backendRef,
            BackendRunDraft(request, emptyList(), emptyList(), ExecutionDomain.HOST),
        )
        val retainedDirectories = hostSnapshot.modules.map { frozen ->
            fixture.runtime.pluginSet.moduleOrder.single {
                it.plugin.identity == frozen.plugin && it.module.id == frozen.id.moduleId
            }.plugin.directory
        }.distinct()
        val shellSnapshot = FrozenRunSnapshot(
            runId = "shell-route-unavailable",
            hostApiMajor = hostSnapshot.hostApiMajor,
            hostApiMinor = hostSnapshot.hostApiMinor,
            kind = hostSnapshot.kind,
            caller = hostSnapshot.caller,
            executionDomain = ExecutionDomain.SHIZUKU_SHELL,
            operation = hostSnapshot.operation,
            requestType = hostSnapshot.requestType,
            successValueType = hostSnapshot.successValueType,
            request = hostSnapshot.request,
            modules = hostSnapshot.modules,
            files = hostSnapshot.files,
            configurations = hostSnapshot.configurations,
            artifacts = emptyList(),
            directoryRetention = fixture.runtime.pluginSet.retainInstalledDirectories(
                retainedDirectories,
            ),
        )
        assertFailsWith<IllegalArgumentException> { coordinator.materializer().materialize(shellSnapshot) }
        shellSnapshot.close()
        hostSnapshot.close()
        assertFalse(java.nio.file.Files.exists(fixture.root.resolve("run-workspaces")))

        ui.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `preparation invokes child through the same registry and waits for cleanup before publishing`() = runBlocking {
        val fixture = runFixture("run-preparation-child")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
        val context = fixture.runtime.pluginContext(H2_PLUGIN_ID, "main")
        val loader = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
        @Suppress("UNCHECKED_CAST")
        val profileType = loader.loadClass("dev.ghostlock.h2fixture.ProfileType")
            .getConstructor(PluginContext::class.java)
            .newInstance(context) as ConfigurationType<Any>
        val configuration = data.configurations.observe(profileType).first().single().ref
        val artifact = data.artifacts.observe("kernel.ko").first().single().ref
        val requestType = loader.loadClass("dev.ghostlock.h2fixture.PreparationRequestFixture")
        val request = requestType.constructors.single { it.parameterCount == 5 }.newInstance(
            listOf(configuration),
            listOf(artifact),
            4,
            null,
            "child",
        ) as PreparationRequest
        val entry = data.preparations.entries().single { it.extension.extensionId == "prepare" }

        val session = data.preparations.start(entry.extension, request)
        val terminal = session.await()
        assertIs<PreparationTerminal.Succeeded>(terminal)
        val beforeFailedChild = data.configurations.observe(profileType).first()
        val failedChildRequest = requestType.constructors.single { it.parameterCount == 5 }.newInstance(
            listOf(configuration),
            listOf(artifact),
            96,
            null,
            "child-cleanup-fail",
        ) as PreparationRequest
        val failedChild = data.preparations.start(entry.extension, failedChildRequest)
        assertIs<PreparationTerminal.NotPublished>(failedChild.await())
        assertEquals(beforeFailedChild, data.configurations.observe(profileType).first())
        failedChild.close()
        assertFalse(java.nio.file.Files.exists(fixture.root.resolve("run-workspaces/sessions")).let { exists ->
            exists && java.nio.file.Files.list(fixture.root.resolve("run-workspaces/sessions")).use { it.findAny().isPresent }
        })
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `nested configuration and artifact refs are frozen and guarded in the destination runtime`() = runBlocking {
        val fixture = runFixture("run-frozen-inputs")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
        val context = fixture.runtime.pluginContext(H2_PLUGIN_ID, "main")
        val loader = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
        @Suppress("UNCHECKED_CAST")
        val profileType = loader.loadClass("dev.ghostlock.h2fixture.ProfileType")
            .getConstructor(PluginContext::class.java)
            .newInstance(context) as ConfigurationType<Any>
        val configuration = data.configurations.observe(profileType).first().single().ref
        val artifact = data.artifacts.observe("kernel.ko").first().single().ref
        val inputsType = loader.loadClass("dev.ghostlock.h2fixture.AttackInputs")
        val inputs = inputsType.constructors.single { it.parameterCount == 2 }.newInstance(configuration, artifact)
        val requestType = loader.loadClass("dev.ghostlock.h2fixture.AttackRequest")
        val request = requestType.constructors.single { it.parameterCount == 3 }.newInstance(4, 20, inputs)
        val backend = fixture.runtime.extensions.coreExtensionRefs("ghostlock.backend").single()

        assertFailsWith<IllegalArgumentException> {
            coordinator.freezeBackend(
                backend,
                BackendRunDraft(request, emptyList(), listOf(artifact), ExecutionDomain.HOST),
            )
        }

        val snapshot = coordinator.freezeBackend(
            backend,
            BackendRunDraft(request, listOf(configuration), listOf(artifact), ExecutionDomain.HOST),
        )
        assertEquals(listOf(configuration), snapshot.configurations.map { it.snapshot.ref })
        assertEquals(listOf(artifact), snapshot.artifacts.map { it.ref })
        val terminal = coordinator.start(snapshot).await()
        assertEquals(PluginRunVerdict.COMPLETED, terminal.verdict)
        assertEquals(1, terminal.facts.size)

        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `materializer rejects a frozen installed payload that drifts before any service is constructed`() = runBlocking {
        val fixture = runFixture("run-payload-drift")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val ui = fixture.runtime.openUiHost(data, NoRunNavigation)
        val backend = assertIs<BackendPluginUiSession>(
            ui.open(ui.entries().single { it.role == PluginUiRole.BACKEND }.exactRef),
        )
        val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
        val snapshot = coordinator.freezeBackend(ui, backend)
        val payload = snapshot.files.single { it.relativePath == "data/profile.json" }.source
        java.nio.file.Files.writeString(payload, "{\"cpu\":99}")

        assertFailsWith<IllegalArgumentException> { coordinator.materializer().materialize(snapshot) }
        assertFalse(java.nio.file.Files.exists(fixture.root.resolve("run-workspaces/sessions/${snapshot.runId}")))

        backend.close()
        ui.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `stop is nonblocking and terminal is published only after runtime cleanup`() = runBlocking {
        val fixture = runFixture("run-stop")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
        val backend = fixture.runtime.extensions.coreExtensionRefs("ghostlock.backend").single()
        val requestType = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
            .loadClass("dev.ghostlock.h2fixture.AttackRequest")
        val request = requestType.constructors.single { it.parameterCount == 3 }.newInstance(99, 20, null)
        val snapshot = coordinator.freezeBackend(
            backend,
            BackendRunDraft(request, emptyList(), emptyList(), ExecutionDomain.HOST),
        )
        val session = coordinator.start(snapshot)
        withTimeout(5_000) { session.state.first { it is PluginRunSessionState.Running } }

        val started = System.nanoTime()
        session.requestStop()
        session.requestStop()
        assertTrue((System.nanoTime() - started) / 1_000_000 < 250)
        val terminal = withTimeout(5_000) { session.await() }
        assertTrue(terminal.verdict == PluginRunVerdict.CANCELLED || terminal.verdict == PluginRunVerdict.UNKNOWN)
        assertTrue(terminal.cleanupFacts.any { it.owner == "workspace" && it.succeeded })
        assertIs<PluginRunSessionState.Closed>(session.state.value)

        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `stop during STARTING still reaches one cleaned terminal`() = runBlocking {
        val fixture = runFixture("run-stop-starting")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
        val backend = fixture.runtime.extensions.coreExtensionRefs("ghostlock.backend").single()
        val requestType = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
            .loadClass("dev.ghostlock.h2fixture.AttackRequest")
        val request = requestType.constructors.single { it.parameterCount == 3 }.newInstance(99, 20, null)
        val session = coordinator.start(coordinator.freezeBackend(
            backend,
            BackendRunDraft(request, emptyList(), emptyList(), ExecutionDomain.HOST),
        ))

        session.requestStop()
        session.requestStop()
        val terminal = withTimeout(5_000) { session.await() }
        assertTrue(terminal.cleanupFacts.any { it.owner == "workspace" && it.succeeded })
        assertIs<PluginRunSessionState.Closed>(session.state.value)

        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `hostile stop and cleanup diagnostics cannot prevent terminal cleanup`() = runBlocking {
        for (cpu in listOf(96, 97)) {
            val fixture = runFixture("run-hostile-$cpu")
            val data = fixture.runtime.openDataRuntime(NoRunDataIo)
            val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
            val backend = fixture.runtime.extensions.coreExtensionRefs("ghostlock.backend").single()
            val requestType = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
                .loadClass("dev.ghostlock.h2fixture.AttackRequest")
            val request = requestType.constructors.single { it.parameterCount == 3 }.newInstance(cpu, 20, null)
            val session = coordinator.start(coordinator.freezeBackend(
                backend,
                BackendRunDraft(request, emptyList(), emptyList(), ExecutionDomain.HOST),
            ))
            assertFalse(session.state is MutableStateFlow<*>)
            if (cpu == 97) {
                withTimeout(5_000) { session.state.first { it is PluginRunSessionState.Running } }
                session.requestStop()
            }
            val terminal = withTimeout(5_000) { session.await() }
            assertEquals(PluginRunVerdict.UNKNOWN, terminal.verdict)
            assertTrue(terminal.cleanupFacts.any { !it.succeeded })
            if (cpu == 97) {
                assertTrue(terminal.cleanupFacts.any {
                    !it.succeeded && it.detail?.contains("ThrowingMessageException") == true
                })
            }
            assertTrue(terminal.cleanupFacts.any { it.owner == "workspace" && it.succeeded })
            assertIs<PluginRunSessionState.Closed>(session.state.value)
            session.close()
            data.close()
            fixture.runtime.close()
        }
    }

    @Test
    fun `parent stop seals preparation context before a late child registration`() = runBlocking {
        val fixture = runFixture("run-parent-stop-before-child")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
        val context = fixture.runtime.pluginContext(H2_PLUGIN_ID, "main")
        val loader = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
        @Suppress("UNCHECKED_CAST")
        val profileType = loader.loadClass("dev.ghostlock.h2fixture.ProfileType")
            .getConstructor(PluginContext::class.java)
            .newInstance(context) as ConfigurationType<Any>
        val configuration = data.configurations.observe(profileType).first().single().ref
        val artifact = data.artifacts.observe("kernel.ko").first().single().ref
        val requestType = loader.loadClass("dev.ghostlock.h2fixture.PreparationRequestFixture")
        val request = requestType.constructors.single { it.parameterCount == 5 }.newInstance(
            listOf(configuration), listOf(artifact), 4, null, "block-child",
        ) as PreparationRequest
        val events = RunRuntimeEvents(fixture.runtime)
        val entry = data.preparations.entries().single { it.extension.extensionId == "prepare" }
        val session = data.preparations.start(entry.extension, request)
        assertTrue(events.awaitPreparation())

        session.requestStop()
        assertIs<PreparationTerminal.NotPublished>(withTimeout(5_000) { session.await() })
        assertTrue(events.values().contains("preparation-child:Refused"))
        assertFalse(java.nio.file.Files.exists(fixture.root.resolve("run-workspaces/sessions")).let { exists ->
            exists && java.nio.file.Files.list(fixture.root.resolve("run-workspaces/sessions")).use {
                it.findAny().isPresent
            }
        })
        session.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `destination rejects frozen operation type drift and value validator rejects malformed completion`() = runBlocking {
        val fixture = runFixture("run-type-drift")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val coordinator = fixture.runtime.runCoordinator(data, fixture.root.resolve("run-workspaces"))
        val backend = fixture.runtime.extensions.coreExtensionRefs("ghostlock.backend").single()
        val requestClass = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
            .loadClass("dev.ghostlock.h2fixture.AttackRequest")
        val request = requestClass.constructors.single { it.parameterCount == 3 }.newInstance(4, 20, null)
        val original = coordinator.freezeBackend(
            backend,
            BackendRunDraft(request, emptyList(), emptyList(), ExecutionDomain.HOST),
        )
        val wrongType = OperationType.Builtin(BuiltinOperationType.STRING, false)
        val requestDrift = original.copyForTest(fixture.runtime, requestType = wrongType, suffix = "request")
        val successDrift = original.copyForTest(fixture.runtime, successValueType = wrongType, suffix = "success")

        assertFailsWith<IllegalArgumentException> { coordinator.start(requestDrift) }
        assertFailsWith<IllegalArgumentException> { coordinator.start(successDrift) }
        assertFalse(operationValueMatches(wrongType, OperationValue.BooleanValue(true)))
        assertFalse(operationValueMatches(
            OperationType.ListType(OperationType.Builtin(BuiltinOperationType.INT32, false), false),
            OperationValue.ListValue(listOf(OperationValue.StringValue("bad"))),
        ))
        assertFalse(operationValueMatches(original.successValueType, OperationValue.StringValue("malformed")))
        assertTrue(operationValueMatches(
            original.successValueType,
            OperationValue.ObjectValue(mapOf("changed" to OperationValue.BooleanValue(true))),
        ))
        original.close()
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `materializer closes transferred source owners when workspace setup fails`() = runBlocking {
        val fixture = runFixture("run-early-materialize-failure")
        val data = fixture.runtime.openDataRuntime(NoRunDataIo)
        val blockedRoot = fixture.root.resolve("blocked-workspace")
        java.nio.file.Files.writeString(blockedRoot, "not a directory")
        val coordinator = fixture.runtime.runCoordinator(data, blockedRoot)
        val backend = fixture.runtime.extensions.coreExtensionRefs("ghostlock.backend").single()
        val requestClass = fixture.runtime.modules.loader(H2_PLUGIN_ID, "main")
            .loadClass("dev.ghostlock.h2fixture.AttackRequest")
        val request = requestClass.constructors.single { it.parameterCount == 3 }.newInstance(4, 20, null)
        val snapshot = coordinator.freezeBackend(
            backend,
            BackendRunDraft(request, emptyList(), emptyList(), ExecutionDomain.HOST),
        )

        assertFails { coordinator.materializer().materialize(snapshot) }
        assertFailsWith<IllegalStateException> { coordinator.materializer().materialize(snapshot) }
        snapshot.close()
        data.close()
        fixture.runtime.close()
    }
}

private data class RunFixture(
    val root: java.nio.file.Path,
    val runtime: PluginRuntimeSet,
)

private fun runFixture(prefix: String): RunFixture {
    val root = createTempDirectory(prefix)
    val archive = h2FixtureArchive(root)
    val manager = PluginManager(root, RUN_HOST)
    manager.installExternal(archive.archive)
    val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
    manager.markReady(runtime.pluginSet)
    return RunFixture(root, runtime)
}

private object NoRunNavigation : PluginNavigation {
    override fun open(route: String) = Unit
    override fun back(): Boolean = false
}

private object NoRunDataIo : PluginDataIo {
    override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? = null
    override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
}

private fun FrozenRunSnapshot.copyForTest(
    runtime: PluginRuntimeSet,
    requestType: OperationType = this.requestType,
    successValueType: OperationType = this.successValueType,
    suffix: String,
): FrozenRunSnapshot {
    require(artifacts.isEmpty())
    val directories = modules.map { frozen ->
        runtime.pluginSet.moduleOrder.single {
            it.plugin.identity == frozen.plugin && it.module.id == frozen.id.moduleId
        }.plugin.directory
    }.distinct()
    return FrozenRunSnapshot(
        runId = "$runId-$suffix",
        hostApiMajor = hostApiMajor,
        hostApiMinor = hostApiMinor,
        kind = kind,
        caller = caller,
        executionDomain = executionDomain,
        operation = operation,
        requestType = requestType,
        successValueType = successValueType,
        request = request,
        modules = modules,
        files = files,
        configurations = configurations,
        artifacts = emptyList(),
        directoryRetention = runtime.pluginSet.retainInstalledDirectories(directories),
    )
}

private class RunRuntimeEvents(runtime: PluginRuntimeSet) {
    private val type = runtime.modules.loader(H2_PLUGIN_ID, "main")
        .loadClass("dev.ghostlock.h2fixture.RuntimeEvents")
    private val instance = type.getField("INSTANCE").get(null)

    fun awaitPreparation(): Boolean = type.getMethod("awaitPreparation").invoke(instance) as Boolean

    @Suppress("UNCHECKED_CAST")
    fun values(): List<String> = (type.getMethod("getEvents").invoke(instance) as List<String>).toList()
}

private val RUN_HOST = HostCompatibility(
    platform = PlatformModel.DESKTOP_LINUX,
    architecture = ArchitectureModel.X86_64,
    platformVersion = null,
    hostApiMajor = 2,
    hostApiMinor = 0,
)
