package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ExtensionArea
import com.ghostlock.plugin.api.v2.ModuleIdentity
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginFailurePhase
import com.ghostlock.plugin.api.v2.PluginIdentity
import com.ghostlock.plugin.api.v2.PluginLogSink
import com.ghostlock.plugin.api.v2.PluginMessages
import com.ghostlock.plugin.api.v2.PluginPaths
import com.ghostlock.plugin.api.v2.PluginArchitecture
import com.ghostlock.plugin.api.v2.PluginPlatform
import com.ghostlock.plugin.api.v2.PluginRuntimeTarget
import com.ghostlock.plugin.api.v2.ServiceContainer
import java.nio.file.Path

data class PluginRuntimeEnvironment(
    val messages: PluginMessages,
    val logs: PluginLogSink,
)

internal class PluginRuntimeContextFactory(
    private val modules: Map<RuntimeModuleId, LoadedPluginModule>,
    private val environment: PluginRuntimeEnvironment,
    private val paths: Map<RuntimeModuleId, PluginPaths> = emptyMap(),
) {
    lateinit var extensions: (RuntimeModuleId) -> ExtensionArea
    lateinit var services: (RuntimeModuleId, RuntimeServiceScope?) -> ServiceContainer

    fun context(moduleId: RuntimeModuleId, scope: RuntimeServiceScope?): PluginContext {
        val loaded = requireNotNull(modules[moduleId]) { "unknown runtime module $moduleId" }
        val plugin = loaded.plugin.toApiIdentity()
        return PluginContextImpl(
            plugin = plugin,
            module = ModuleIdentity(plugin, loaded.module.id),
            extensions = extensions(moduleId),
            services = services(moduleId, scope),
            paths = paths[moduleId] ?: UnavailablePluginPaths,
            messages = environment.messages,
            logs = environment.logs,
        )
    }

    fun failure(
        moduleId: RuntimeModuleId,
        subject: String,
        phase: PluginFailurePhase,
        error: Throwable,
    ): PluginFailure {
        val loaded = requireNotNull(modules[moduleId])
        val plugin = loaded.plugin.toApiIdentity()
        return PluginFailure(
            plugin = plugin,
            module = ModuleIdentity(plugin, loaded.module.id),
            subject = subject,
            phase = phase,
            detail = error.message ?: error::class.java.name,
            cause = error,
        )
    }
}

private data class PluginContextImpl(
    override val plugin: PluginIdentity,
    override val module: ModuleIdentity,
    override val extensions: ExtensionArea,
    override val services: ServiceContainer,
    override val paths: PluginPaths,
    override val messages: PluginMessages,
    override val logs: PluginLogSink,
) : PluginContext

private object UnavailablePluginPaths : PluginPaths {
    override fun nativeLibrary(logicalName: String): Path =
        throw IllegalStateException("native libraries are available only from a materialized run workspace")
}

internal fun InstalledPluginPackage.toApiIdentity(): PluginIdentity = PluginIdentity(
    id = identity.pluginId,
    versionCode = identity.versionCode,
    target = PluginRuntimeTarget(
        platform = PluginPlatform.valueOf(identity.target.platform.name),
        architecture = PluginArchitecture.valueOf(identity.target.architecture.name),
        minimumPlatformVersion = identity.target.minimumPlatformVersion,
    ),
    semanticContentRoot = identity.semanticContentRoot,
)
