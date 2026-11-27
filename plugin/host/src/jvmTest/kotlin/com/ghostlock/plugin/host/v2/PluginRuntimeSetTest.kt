package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ExtensionPointName
import com.ghostlock.plugin.api.v2.PluginArchitecture
import com.ghostlock.plugin.api.v2.ServiceKey
import com.ghostlock.plugin.api.v2.ServiceScope
import com.ghostlock.plugin.core.v2.ArchitectureModel
import com.ghostlock.plugin.core.v2.PlatformModel
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PluginRuntimeSetTest {
    @Test
    fun `diamond consumers share owner class and undeclared module cannot see it`() {
        val fixture = installedRuntime("runtime-diamond")
        fixture.use {
            val runtime = fixture.runtime
            fixture.manager.markReady(runtime.pluginSet)
            val owner = runtime.modules.loader(H2_PLUGIN_ID, "main").loadClass(fixture.archive.ownerClassName)
            val fromA = runtime.modules.loader(H2_PLUGIN_ID, "consumerA").loadClass(fixture.archive.ownerClassName)
            val fromB = runtime.modules.loader(H2_PLUGIN_ID, "consumerB").loadClass(fixture.archive.ownerClassName)

            assertSame(owner, fromA)
            assertSame(owner, fromB)
            assertEquals(listOf("attack"), runtime.operations.surfaces.map { it.id.localId })
            assertFailsWith<ClassNotFoundException> {
                runtime.modules.loader(H2_PLUGIN_ID, "isolated").loadClass(fixture.archive.ownerClassName)
            }
        }
    }

    @Test
    fun `dependency-owned class duplicated by consumer is rejected`() {
        val root = createTempDirectory("runtime-duplicate")
        val archive = h2FixtureArchive(root, duplicateOwnerInConsumer = true)
        val manager = PluginManager(root, DESKTOP_HOST)
        manager.installExternal(archive.archive)

        assertFailsWith<IllegalArgumentException> {
            manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment())
        }
    }

    @Test
    fun `plugin code root cannot package a protected Host API class`() {
        val root = createTempDirectory("runtime-protected-class")
        val archive = h2FixtureArchive(root, protectedClassInConsumer = true)
        val manager = PluginManager(root, DESKTOP_HOST)
        manager.installExternal(archive.archive)

        assertFailsWith<IllegalArgumentException> {
            manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment())
        }
    }

    @Test
    fun `dependency-owned implementation is rejected and optional module is isolated`() {
        val root = createTempDirectory("runtime-misowned-service")
        val archive = h2FixtureArchive(root, misownedServiceImplementation = true)
        val manager = PluginManager(root, DESKTOP_HOST)
        manager.installExternal(archive.archive)

        val runtime = requireNotNull(
            manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime,
        )
        runtime.use {
            assertEquals(1, runtime.services.failures().size)
        }
    }

    @Test
    fun `broken optional operation surface is isolated after core point admission`() {
        val root = createTempDirectory("runtime-optional-operation")
        val archive = h2FixtureArchive(root, optionalBrokenOperation = true)
        val manager = PluginManager(root, DESKTOP_HOST)
        manager.installExternal(archive.archive)

        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        runtime.use {
            assertEquals(listOf("attack"), runtime.operations.surfaces.map { it.id.localId })
            assertEquals(1, runtime.operations.failures().size)
            assertEquals(
                listOf("attack"),
                runtime.extensions.coreContributions("ghostlock.operationSurface").map { it.model.id },
            )
            val exact = runtime.extensions.coreExtensionRefs("ghostlock.operationSurface").single()
            assertEquals(runtime.pluginContext(H2_PLUGIN_ID, "main").plugin, exact.plugin)
            assertEquals("main", exact.moduleId)
            assertEquals("ghostlock.operationSurface", exact.extensionPointId)
            assertEquals("attack", exact.extensionId)
            assertEquals("attack", runtime.extensions.requireCoreContribution(exact).model.id)

            listOf(
                exact.copy(extensionPointId = "ghostlock.backend"),
                exact.copy(extensionId = "missing"),
                exact.copy(moduleId = "consumerA"),
                exact.copy(plugin = exact.plugin.copy(id = "dev.ghostlock.other")),
                exact.copy(plugin = exact.plugin.copy(versionCode = exact.plugin.versionCode + 1)),
                exact.copy(
                    plugin = exact.plugin.copy(
                        target = exact.plugin.target.copy(architecture = PluginArchitecture.ARM64),
                    ),
                ),
                exact.copy(plugin = exact.plugin.copy(semanticContentRoot = "ff".repeat(32))),
            ).forEach { drifted ->
                assertFailsWith<IllegalStateException> {
                    runtime.extensions.requireCoreContribution(drifted)
                }
            }
        }
    }

    @Test
    fun `extensions are ordered lazy cached and closed in reverse acquisition order`() {
        val fixture = installedRuntime("runtime-extensions")
        val runtime = fixture.runtime
        fixture.manager.markReady(runtime.pluginSet)
        val mainLoader = runtime.modules.loader(H2_PLUGIN_ID, "main")
        @Suppress("UNCHECKED_CAST")
        val pointType = mainLoader.loadClass(fixture.archive.pointClassName) as Class<Any>
        val point = ExtensionPointName("$H2_PLUGIN_ID.point", pointType)
        val area = runtime.pluginContext(H2_PLUGIN_ID, "main").extensions

        assertEquals(
            setOf(
                "ghostlock.backend",
                "ghostlock.preparationTool",
                "ghostlock.extractor",
                "ghostlock.customExecutor",
                "ghostlock.configurationType",
                "ghostlock.configurationImporter",
                "ghostlock.configurationExporter",
                "ghostlock.configurationResource",
                "ghostlock.artifactResource",
                "ghostlock.operationSurface",
            ),
            runtime.extensions.registeredCorePoints(),
        )

        val first = area.extensions(point)
        val second = area.extensions(point)
        assertEquals(listOf("b", "a"), first.map { it.javaClass.getMethod("source").invoke(it) })
        assertSame(first[0], second[0])
        assertSame(first[1], second[1])
        assertEquals(2, runtime.extensions.failures().size)
        assertEquals(1, runtimeEvents(runtime).count { it == "throwing-extension-constructor" })

        @Suppress("UNCHECKED_CAST")
        val beanType = mainLoader.loadClass("dev.ghostlock.h2fixture.ProviderBean") as Class<Any>
        val beans = area.extensions(ExtensionPointName("$H2_PLUGIN_ID.bean", beanType))
        assertEquals("cpu", beans.single().javaClass.getMethod("getLabel").invoke(beans.single()))

        val events = runtimeEvents(runtime)
        runtime.close()
        assertTrue(events.indexOf("extension-a") < events.indexOf("extension-b"))
    }

    @Test
    fun `session services are singleton per scope and distinct across scopes`() {
        val fixture = installedRuntime("runtime-services")
        fixture.use {
            val runtime = fixture.runtime
            fixture.manager.markReady(runtime.pluginSet)
            @Suppress("UNCHECKED_CAST")
            val serviceType = runtime.modules.loader(H2_PLUGIN_ID, "main")
                .loadClass(fixture.archive.serviceClassName) as Class<Any>
            val key = ServiceKey(serviceType)
            val rootServices = runtime.pluginContext(H2_PLUGIN_ID, "main").services
            listOf("HostScopedService", "PluginScopedService").forEach { simpleName ->
                @Suppress("UNCHECKED_CAST")
                val type = runtime.modules.loader(H2_PLUGIN_ID, "main")
                    .loadClass("dev.ghostlock.h2fixture.$simpleName") as Class<Any>
                val rootKey = ServiceKey(type)
                assertSame(rootServices.service(rootKey), rootServices.service(rootKey))
            }
            assertFailsWith<IllegalArgumentException> {
                rootServices.service(key)
            }

            val firstScope = runtime.openServiceScope(ServiceScope.UI_SESSION)
            val secondScope = runtime.openServiceScope(ServiceScope.UI_SESSION)
            val first = firstScope.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(key)
            val again = firstScope.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(key)
            val second = secondScope.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(key)
            assertSame(first, again)
            assertNotSame(first, second)

            listOf(
                ServiceScope.PREPARATION_SESSION to "PreparationScopedService",
                ServiceScope.RUN_SESSION to "RunScopedService",
            ).forEach { (scopeKind, simpleName) ->
                @Suppress("UNCHECKED_CAST")
                val type = runtime.modules.loader(H2_PLUGIN_ID, "main")
                    .loadClass("dev.ghostlock.h2fixture.$simpleName") as Class<Any>
                val scoped = runtime.openServiceScope(scopeKind)
                val scopedKey = ServiceKey(type)
                assertSame(
                    scoped.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(scopedKey),
                    scoped.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(scopedKey),
                )
                scoped.close()
            }
            secondScope.close()
            firstScope.close()
        }
    }

    @Test
    fun `scope close owns an instance whose construction already started`() {
        val fixture = installedRuntime("runtime-service-close-race")
        fixture.use {
            val runtime = fixture.runtime
            fixture.manager.markReady(runtime.pluginSet)
            val mainLoader = runtime.modules.loader(H2_PLUGIN_ID, "main")
            @Suppress("UNCHECKED_CAST")
            val serviceType = mainLoader.loadClass(fixture.archive.serviceClassName) as Class<Any>
            val eventsType = mainLoader.loadClass("dev.ghostlock.h2fixture.RuntimeEvents")
            val events = eventsType.getField("INSTANCE").get(null)
            eventsType.getMethod("resetServiceConstructionBarrier").invoke(events)
            val scope = runtime.openServiceScope(ServiceScope.UI_SESSION)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val resolve = executor.submit<Any> {
                    scope.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(ServiceKey(serviceType))
                }
                assertEquals(true, eventsType.getMethod("awaitServiceConstruction").invoke(events))
                val closeStarted = CountDownLatch(1)
                val close = executor.submit {
                    closeStarted.countDown()
                    scope.close()
                }
                assertTrue(closeStarted.await(5, TimeUnit.SECONDS))
                assertEquals(false, close.isDone)
                eventsType.getMethod("releaseServiceConstruction").invoke(events)
                resolve.get(5, TimeUnit.SECONDS)
                close.get(5, TimeUnit.SECONDS)
                @Suppress("UNCHECKED_CAST")
                val recorded = eventsType.getMethod("getEvents").invoke(events) as List<String>
                assertTrue(recorded.any { it.startsWith("service-") })
            } finally {
                executor.shutdownNow()
            }
        }
    }

    @Test
    fun `scope close and runtime close serialize without duplicate or skipped owners`() {
        val fixture = installedRuntime("runtime-concurrent-scope-close")
        val runtime = fixture.runtime
        fixture.manager.markReady(runtime.pluginSet)
        val mainLoader = runtime.modules.loader(H2_PLUGIN_ID, "main")
        @Suppress("UNCHECKED_CAST")
        val uiType = mainLoader.loadClass(fixture.archive.serviceClassName) as Class<Any>
        @Suppress("UNCHECKED_CAST")
        val hostType = mainLoader.loadClass("dev.ghostlock.h2fixture.HostScopedService") as Class<Any>
        runtime.pluginContext(H2_PLUGIN_ID, "main").services.service(ServiceKey(hostType))
        val firstScope = runtime.openServiceScope(ServiceScope.UI_SESSION)
        val secondScope = runtime.openServiceScope(ServiceScope.UI_SESSION)
        firstScope.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(ServiceKey(uiType))
        secondScope.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(ServiceKey(uiType))
        val executor = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val closeScope = executor.submit { start.await(); firstScope.close() }
            val closeRuntime = executor.submit { start.await(); runtime.close() }
            start.countDown()
            closeScope.get(5, TimeUnit.SECONDS)
            closeRuntime.get(5, TimeUnit.SECONDS)
            val events = runtimeEvents(runtime).filter { it.startsWith("service-") }
            assertEquals(3, events.size)
            assertEquals(3, events.toSet().size)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `state persists restores and corrupt file disables only that component`() {
        val root = createTempDirectory("runtime-state")
        val archive = h2FixtureArchive(root)
        val manager = PluginManager(root, DESKTOP_HOST)
        manager.installExternal(archive.archive)

        val first = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        manager.markReady(first.pluginSet)
        val statuses = first.states.snapshot()
        val status = statuses.getValue(stateId("settings")) as StateComponentStatus.Enabled
        assertTrue(statuses.getValue(stateId("invalidDefault")) is StateComponentStatus.Disabled)
        assertTrue(statuses.getValue(stateId("missingSerializer")) is StateComponentStatus.Disabled)
        status.component.javaClass.getMethod("update", Int::class.javaPrimitiveType).invoke(status.component, 7)
        val stateFile = root.resolve("plugin-state/$H2_PLUGIN_ID/main/settings/settings.json")
        first.close()
        assertTrue(Files.exists(stateFile) && Files.readString(stateFile).contains("\"attempts\":7"))

        val second = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        manager.markReady(second.pluginSet)
        val secondStatuses = second.states.snapshot()
        val restored = secondStatuses.getValue(stateId("settings")) as StateComponentStatus.Enabled
        assertTrue(secondStatuses.getValue(stateId("throwingLoad")) is StateComponentStatus.Disabled)
        val state = restored.component.getState()
        assertEquals(7, state.javaClass.getMethod("getAttempts").invoke(state))
        val secondEvents = runtimeEvents(second)
        second.close()
        assertTrue("state-invalid-default" in secondEvents)
        assertTrue("state-throwing-load" in secondEvents)

        Files.writeString(stateFile, "damaged")
        val third = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        manager.markReady(third.pluginSet)
        val disabled = third.states.snapshot().getValue(stateId("settings")) as StateComponentStatus.Disabled
        assertEquals(stateFile, disabled.preservedStateFile)
        assertEquals("damaged", Files.readString(stateFile))
        third.close()

        Files.delete(stateFile)
        val fourth = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        manager.markReady(fourth.pluginSet)
        val fourthStatus = fourth.states.snapshot().getValue(stateId("settings")) as StateComponentStatus.Enabled
        fourthStatus.component.javaClass.getMethod("update", Int::class.javaPrimitiveType).invoke(fourthStatus.component, 0)
        fourth.close()
        assertTrue(fourth.states.snapshot().getValue(stateId("settings")) is StateComponentStatus.Disabled)
    }

    @Test
    fun `close failures do not block remaining owners loaders or directory release`() {
        val fixture = installedRuntime("runtime-close-failures")
        val runtime = fixture.runtime
        fixture.manager.markReady(runtime.pluginSet)
        val mainLoader = runtime.modules.loader(H2_PLUGIN_ID, "main")
        @Suppress("UNCHECKED_CAST")
        val pointType = mainLoader.loadClass(fixture.archive.pointClassName) as Class<Any>
        runtime.pluginContext(H2_PLUGIN_ID, "main").extensions.extensions(
            ExtensionPointName("$H2_PLUGIN_ID.point", pointType),
        )
        @Suppress("UNCHECKED_CAST")
        val serviceType = mainLoader.loadClass(fixture.archive.serviceClassName) as Class<Any>
        val scope = runtime.openServiceScope(ServiceScope.UI_SESSION)
        scope.view(RuntimeModuleId(H2_PLUGIN_ID, "main")).service(ServiceKey(serviceType))
        val eventType = mainLoader.loadClass("dev.ghostlock.h2fixture.RuntimeEvents")
        val eventInstance = eventType.getField("INSTANCE").get(null)
        eventType.getMethod("setFailExtensionClose", Boolean::class.javaPrimitiveType).invoke(eventInstance, true)
        eventType.getMethod("setFailServiceClose", Boolean::class.javaPrimitiveType).invoke(eventInstance, true)
        val identity = runtime.pluginSet.plugins.single().installed.identity

        val failure = assertFailsWith<PluginRuntimeCloseException> { runtime.close() }
        assertTrue(failure.failures.size >= 2)
        val events = eventType.getMethod("getEvents").invoke(eventInstance) as List<*>
        assertTrue("state" in events)
        assertTrue("extension-b" in events)
        assertTrue(events.any { it.toString().startsWith("service-") })
        assertTrue(fixture.manager.requestUninstall(identity))
        assertTrue(Files.notExists(rootDirectory(fixture).resolve("plugins/$H2_PLUGIN_ID/${identity.directoryName}")))
    }

    private fun installedRuntime(prefix: String): RuntimeFixture {
        val root = createTempDirectory(prefix)
        val archive = h2FixtureArchive(root)
        val manager = PluginManager(root, DESKTOP_HOST)
        manager.installExternal(archive.archive)
        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        return RuntimeFixture(archive, manager, runtime)
    }

    @Suppress("UNCHECKED_CAST")
    private fun runtimeEvents(runtime: PluginRuntimeSet): MutableList<String> {
        val type = runtime.modules.loader(H2_PLUGIN_ID, "main").loadClass("dev.ghostlock.h2fixture.RuntimeEvents")
        val instance = type.getField("INSTANCE").get(null)
        return type.getMethod("getEvents").invoke(instance) as MutableList<String>
    }

    private fun stateId(localId: String) = StateComponentId(H2_PLUGIN_ID, "main", localId)
}

private fun rootDirectory(fixture: RuntimeFixture): java.nio.file.Path = fixture.archive.archive.parent

private data class RuntimeFixture(
    val archive: H2FixtureArchive,
    val manager: PluginManager,
    val runtime: PluginRuntimeSet,
) : AutoCloseable {
    override fun close() = runtime.close()
}

private val DESKTOP_HOST = HostCompatibility(
    platform = PlatformModel.DESKTOP_LINUX,
    architecture = ArchitectureModel.X86_64,
    platformVersion = null,
    hostApiMajor = 2,
    hostApiMinor = 0,
)
