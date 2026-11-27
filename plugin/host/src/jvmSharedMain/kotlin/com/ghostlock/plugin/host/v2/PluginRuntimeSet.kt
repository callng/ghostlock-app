package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.ServiceScope
import java.nio.file.Path

class PluginRuntimeSet private constructor(
    val pluginSet: PluginSet,
    val modules: PluginModuleRuntime,
    val extensions: PluginExtensionRuntime,
    val services: PluginServiceRuntime,
    val states: PersistentStateStore,
    val operations: OperationRuntimeAdmission,
    private val contexts: PluginRuntimeContextFactory,
) : AutoCloseable {
    private var closed = false

    fun pluginContext(pluginId: String, moduleId: String): PluginContext =
        contexts.context(RuntimeModuleId(pluginId, moduleId), null)

    fun openServiceScope(scope: ServiceScope): ScopedServiceContainer = services.openScope(scope)

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val failures = ArrayList<Throwable>()
        closeInto(states, failures)
        closeInto(extensions, failures)
        closeInto(services, failures)
        closeInto(modules, failures)
        closeInto(pluginSet, failures)
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more PluginSet runtime owners failed to close", failures)
        }
    }

    companion object {
        fun open(
            pluginSet: PluginSet,
            stateRoot: Path,
            classLoaders: ModuleClassLoaderFactory,
            environment: PluginRuntimeEnvironment,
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
