package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.ServiceScope
import com.ghostlock.plugin.ui.v2.PluginNavigation
import java.nio.file.Path

class PluginRuntimeSet private constructor(
    val pluginSet: PluginSet,
    val modules: PluginModuleRuntime,
    val extensions: PluginExtensionRuntime,
    val services: PluginServiceRuntime,
    val states: PersistentStateStore,
    val operations: OperationRuntimeAdmission,
    private val contexts: PluginRuntimeContextFactory,
    private val dataRoot: Path,
    private val classLoaders: ModuleClassLoaderFactory,
    private val environment: PluginRuntimeEnvironment,
    private val hostApiMajor: Int,
    private val hostApiMinor: Int,
) : AutoCloseable {
    private val uiHosts = ArrayList<PluginUiHost>()
    private var activeUiHostOpenCalls = 0
    private var dataRuntime: PluginDataRuntime? = null
    private var activeDataRuntimeOpenCalls = 0
    private var state = RuntimeSetState.OPEN

    fun pluginContext(pluginId: String, moduleId: String): PluginContext =
        contexts.context(RuntimeModuleId(pluginId, moduleId), null)

    fun openServiceScope(scope: ServiceScope): ScopedServiceContainer = services.openScope(scope)

    fun runCoordinator(dataRuntime: PluginDataRuntime, workspaceRoot: Path): PluginRunCoordinator {
        synchronized(this) {
            requireOpen("open a run coordinator")
            require(this.dataRuntime === dataRuntime && dataRuntime.owner === this) {
                "run coordinator data runtime is not owned by this plugin runtime"
            }
        }
        return PluginRunCoordinator(
            source = this,
            dataRuntime = dataRuntime,
            workspaceRoot = workspaceRoot,
            classLoaders = classLoaders,
            environment = environment,
            hostApiMajor = hostApiMajor,
            hostApiMinor = hostApiMinor,
        ).also(dataRuntime::bindRunCoordinator)
    }

    fun openDataRuntime(io: PluginDataIo): PluginDataRuntime =
        openDataRuntime(io, PreparationRuntimeHooks.None)

    internal fun openDataRuntime(
        io: PluginDataIo,
        preparationHooks: PreparationRuntimeHooks,
    ): PluginDataRuntime {
        synchronized(this) {
            requireOpen("open a data runtime")
            check(dataRuntime == null && activeDataRuntimeOpenCalls == 0) {
                "plugin runtime already owns a data runtime"
            }
            activeDataRuntimeOpenCalls++
        }
        try {
            createNoFollowDirectories(requireNotNull(dataRoot.parent), Path.of(dataRoot.fileName.toString()))
            val opened = PluginDataRuntime.open(
                owner = this,
                root = dataRoot,
                extensions = extensions,
                modules = modules,
                services = services,
                contexts = contexts,
                io = io,
                preparationHooks = preparationHooks,
            )
            synchronized(this) {
                check(state == RuntimeSetState.OPEN) { "plugin runtime closed while opening a data runtime" }
                check(dataRuntime == null)
                dataRuntime = opened
            }
            return opened
        } finally {
            synchronized(this) { activeDataRuntimeOpenCalls-- }
        }
    }

    @Synchronized
    internal fun dataRuntimeClosed(runtime: PluginDataRuntime) {
        check(dataRuntime === runtime) { "data runtime is not owned by this plugin runtime" }
        dataRuntime = null
    }

    fun openUiHost(
        dataRuntime: PluginDataRuntime,
        navigation: PluginNavigation,
    ): PluginUiHost {
        synchronized(this) {
            requireOpen("open a UI Host")
            require(this.dataRuntime === dataRuntime && dataRuntime.owner === this) {
                "UI Host data runtime is not owned by this plugin runtime"
            }
            activeUiHostOpenCalls++
        }
        var leaseAcquired = false
        var registered = false
        try {
            dataRuntime.acquireUiLease()
            leaseAcquired = true
            synchronized(this) {
                requireOpen("open a UI Host")
                check(this.dataRuntime === dataRuntime) { "data runtime closed while opening a UI Host" }
            }
            val host = PluginUiHost.open(
                owner = this,
                modules = modules,
                extensions = extensions,
                services = services,
                contexts = contexts,
                dataRuntime = dataRuntime,
                navigation = navigation,
            )
            synchronized(this) {
                check(state == RuntimeSetState.OPEN) { "plugin runtime closed while opening a UI Host" }
                uiHosts += host
                registered = true
            }
            return host
        } finally {
            synchronized(this) { activeUiHostOpenCalls-- }
            if (leaseAcquired && !registered) dataRuntime.releaseUiLease()
        }
    }

    internal fun uiHostClosed(host: PluginUiHost) {
        synchronized(this) {
            check(host in uiHosts) { "UI Host is not owned by this runtime" }
            check(uiHosts.remove(host))
        }
        host.runtimeUnregistered()
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                RuntimeSetState.CLOSED -> return
                RuntimeSetState.CLOSING -> throw PluginUiBusyException("plugin runtime close is already in progress")
                RuntimeSetState.OPEN -> Unit
            }
            if (activeUiHostOpenCalls != 0 || uiHosts.isNotEmpty() ||
                activeDataRuntimeOpenCalls != 0 || dataRuntime != null
            ) {
                throw PluginUiBusyException(
                    "plugin runtime still has $activeUiHostOpenCalls UI Host open call(s) and " +
                        "${uiHosts.size} open UI Host(s), plus $activeDataRuntimeOpenCalls data runtime open call(s) " +
                        "and ${if (dataRuntime == null) 0 else 1} open data runtime",
                )
            }
            state = RuntimeSetState.CLOSING
        }
        val failures = ArrayList<Throwable>()
        closeInto(states, failures)
        closeInto(extensions, failures)
        closeInto(services, failures)
        closeInto(modules, failures)
        closeInto(pluginSet, failures)
        synchronized(this) { state = RuntimeSetState.CLOSED }
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more PluginSet runtime owners failed to close", failures)
        }
    }

    private fun requireOpen(action: String) {
        check(state == RuntimeSetState.OPEN) { "cannot $action after plugin runtime close begins" }
    }

    companion object {
        fun open(
            pluginSet: PluginSet,
            stateRoot: Path,
            classLoaders: ModuleClassLoaderFactory,
            environment: PluginRuntimeEnvironment,
            compatibility: HostCompatibility,
        ): PluginRuntimeSet {
            val opened = ArrayList<AutoCloseable>()
            try {
                val modules = PluginModuleRuntime.open(pluginSet, classLoaders).also(opened::add)
                val loadedModules = pluginSet.moduleOrder.associateBy {
                    RuntimeModuleId(it.plugin.identity.pluginId, it.module.id)
                }
                val contexts = PluginRuntimeContextFactory(loadedModules, environment)
                val services = PluginServiceRuntime(pluginSet, modules, contexts).also(opened::add)
                val extensions = PluginExtensionRuntime(pluginSet, modules, contexts).also(opened::add)
                contexts.extensions = extensions::view
                contexts.services = services::view
                val operations = OperationRuntimeAdmission(modules, services, extensions, contexts)
                val states = PersistentStateStore(stateRoot, pluginSet, modules, contexts).also(opened::add)
                return PluginRuntimeSet(
                    pluginSet,
                    modules,
                    extensions,
                    services,
                    states,
                    operations,
                    contexts,
                    stateRoot.toAbsolutePath().normalize().resolve("plugin-data-v2"),
                    classLoaders,
                    environment,
                    compatibility.hostApiMajor,
                    compatibility.hostApiMinor,
                )
            } catch (error: Throwable) {
                val failures = arrayListOf(error)
                opened.asReversed().forEach { closeInto(it, failures) }
                closeInto(pluginSet, failures)
                failures.drop(1).forEach(error::addSuppressed)
                throw error
            }
        }
    }
}

private enum class RuntimeSetState {
    OPEN,
    CLOSING,
    CLOSED,
}

class PluginRuntimeBuildResult internal constructor(
    val runtime: PluginRuntimeSet?,
    val unavailable: Map<String, String>,
    val installedButUnselected: Set<String>,
    val corruptSelections: Set<String>,
    val minimalHostReason: String?,
) {
    init {
        require((runtime == null) == (minimalHostReason != null)) {
            "minimal Host must not expose a plugin runtime"
        }
    }
}

private fun closeInto(closeable: AutoCloseable, failures: MutableList<Throwable>) {
    try {
        closeable.close()
    } catch (error: Throwable) {
        failures += error
    }
}
