package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationDocument
import com.ghostlock.plugin.api.v2.ConfigurationRepositoryFactory
import com.ghostlock.plugin.api.v2.ConfigurationRunDecoder
import com.ghostlock.plugin.api.v2.ConfigurationRunDecodeContext
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import com.ghostlock.plugin.api.v2.FrozenConfigurationSnapshot
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.ExternalEffectState
import com.ghostlock.plugin.api.v2.FrozenRefStatus
import com.ghostlock.plugin.api.v2.OperationCall
import com.ghostlock.plugin.api.v2.OperationCallResult
import com.ghostlock.plugin.api.v2.OperationFact
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.PluginPaths
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginTypeId
import com.ghostlock.plugin.api.v2.RunArtifact
import com.ghostlock.plugin.api.v2.RunResources
import com.ghostlock.plugin.api.v2.ServiceScope
import java.util.concurrent.CompletableFuture
import java.util.Collections
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface PluginRunSessionState {
    data object Starting : PluginRunSessionState
    data object Running : PluginRunSessionState
    data object StopRequested : PluginRunSessionState
    data object Closing : PluginRunSessionState
    data class Closed(val terminal: PluginRunTerminal) : PluginRunSessionState
}

enum class PluginRunVerdict {
    COMPLETED,
    REFUSED,
    FAILED,
    CANCELLED,
    UNKNOWN,
}

data class RunCleanupFact(
    val owner: String,
    val succeeded: Boolean,
    val detail: String?,
)

class PluginRunTerminal(
    val runId: String,
    val primaryOutcome: OperationCallResult?,
    facts: List<OperationFact>,
    cleanupFacts: List<RunCleanupFact>,
    val runtimeFailure: String?,
    val verdict: PluginRunVerdict,
) {
    val facts: List<OperationFact> = java.util.List.copyOf(facts)
    val cleanupFacts: List<RunCleanupFact> = java.util.List.copyOf(cleanupFacts)
}

@OptIn(DelicateCoroutinesApi::class)
class PluginRunSession internal constructor(
    private val runtime: PluginRunRuntime,
) : AutoCloseable {
    private val mutableState = MutableStateFlow<PluginRunSessionState>(PluginRunSessionState.Starting)
    private val terminal = CompletableDeferred<PluginRunTerminal>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var operationJob: Job? = null
    private var stopRequested = false
    private var closing = false
    private var stopDelivery: CompletableFuture<List<Throwable>>? = null

    val state: StateFlow<PluginRunSessionState> = mutableState.asStateFlow()

    init {
        operationJob = scope.launch(start = CoroutineStart.ATOMIC) {
            synchronized(this@PluginRunSession) {
                if (!stopRequested) mutableState.value = PluginRunSessionState.Running
            }
            var outcome: OperationCallResult? = null
            var runtimeFailure: String? = null
            try {
                outcome = runtime.registry.invoke(OperationCall(runtime.workspace.operation, runtime.workspace.request))
            } catch (error: Throwable) {
                runtimeFailure = safeRunDetail(error)
            } finally {
                synchronized(this@PluginRunSession) { closing = true }
                mutableState.value = PluginRunSessionState.Closing
                val stopCleanup = synchronized(this@PluginRunSession) { stopDelivery }
                    ?.runCatching { join() }
                    ?.fold(
                        onSuccess = { failures ->
                            if (failures.isEmpty()) listOf(RunCleanupFact("stop-handlers", true, null)) else
                                failures.map { RunCleanupFact("stop-handlers", false, safeRunDetail(it)) }
                        },
                        onFailure = { listOf(RunCleanupFact("stop-handlers", false, safeRunDetail(it))) },
                    ).orEmpty()
                val cleanup = stopCleanup + runtime.closeRuntime()
                val verdict = verdict(outcome, runtimeFailure, cleanup)
                val completed = PluginRunTerminal(
                    runtime.workspace.runId,
                    outcome,
                    runtime.recordedFacts(),
                    cleanup,
                    runtimeFailure,
                    verdict,
                )
                mutableState.value = PluginRunSessionState.Closed(completed)
                terminal.complete(completed)
                scope.cancel()
            }
        }
    }

    suspend fun await(): PluginRunTerminal = terminal.await()

    fun requestStop() {
        val job = synchronized(this) {
            if (terminal.isCompleted || closing || stopRequested) return
            stopRequested = true
            runtime.registry.stopAccepting()
            mutableState.value = PluginRunSessionState.StopRequested
            stopDelivery = CompletableFuture.supplyAsync(runtime::requestStopHandlers)
            operationJob
        }
        job?.cancel()
    }

    override fun close() {
        requestStop()
        runBlocking { await() }
    }

    private fun verdict(
        outcome: OperationCallResult?,
        runtimeFailure: String?,
        cleanup: List<RunCleanupFact>,
    ): PluginRunVerdict {
        if (runtimeFailure != null || cleanup.any { !it.succeeded }) return PluginRunVerdict.UNKNOWN
        return when (outcome) {
            is OperationOutcome.Completed -> PluginRunVerdict.COMPLETED
            is OperationOutcome.Refused -> PluginRunVerdict.REFUSED
            is OperationOutcome.Failed -> PluginRunVerdict.FAILED
            is OperationOutcome.Cancelled -> PluginRunVerdict.CANCELLED
            is OperationOutcome.Unknown, null -> PluginRunVerdict.UNKNOWN
        }
    }
}

class PluginRunRuntime private constructor(
    internal val workspace: MaterializedRunWorkspace,
    private val pluginSet: PluginSet,
    private val modules: PluginModuleRuntime,
    private val services: PluginServiceRuntime,
    private val extensions: PluginExtensionRuntime,
    private val runScope: ScopedServiceContainer,
    internal val registry: OperationRegistryImpl,
    private val configurationDecoders: List<AdmittedRunDecoder>,
) {
    private var started = false
    private var closed = false

    @Synchronized
    fun start(): PluginRunSession {
        check(!started && !closed) { "plugin run runtime can be started exactly once" }
        started = true
        return PluginRunSession(this)
    }

    internal fun recordedFacts(): List<OperationFact> = registry.facts()

    internal fun requestStopHandlers(): List<Throwable> = runScope.requestStopHandlers()

    internal fun closeRuntime(): List<RunCleanupFact> {
        synchronized(this) {
            if (closed) return emptyList()
            closed = true
        }
        val facts = ArrayList<RunCleanupFact>()
        closeWithFact("dispatchers", registry, facts)
        closeWithFact("run-session-services", runScope, facts)
        configurationDecoders.asReversed().forEach { decoder ->
            closeWithFact("configuration-decoder:${decoder.typeId.localId}", decoder.decoder, facts)
        }
        closeWithFact("extensions", extensions, facts)
        closeWithFact("services", services, facts)
        closeWithFact("module-loaders", modules, facts)
        closeWithFact("plugin-set", pluginSet, facts)
        closeWithFact("workspace", workspace, facts)
        return java.util.List.copyOf(facts)
    }

    companion object {
        internal fun open(
            workspace: MaterializedRunWorkspace,
            classLoaders: ModuleClassLoaderFactory,
            environment: PluginRuntimeEnvironment,
        ): PluginRunRuntime {
            require(workspace.executionDomain == ExecutionDomain.HOST) {
                "in-process plugin runtime accepts HOST runs only"
            }
            workspace.plugins.forEach { installed ->
                val range = installed.admitted.manifest.hostApi
                val maximumMinor = range.maxMinor
                require(
                    range.major == workspace.hostApiMajor &&
                        workspace.hostApiMinor >= range.minMinor &&
                        (maximumMinor == null || workspace.hostApiMinor <= maximumMinor),
                ) { "materialized plugin is incompatible with the frozen Host API" }
            }
            val opened = ArrayList<AutoCloseable>()
            try {
                val pluginSet = workspace.toPluginSet().also(opened::add)
                val modules = PluginModuleRuntime.open(pluginSet, classLoaders).also(opened::add)
                val loaded = pluginSet.moduleOrder.associateBy {
                    RuntimeModuleId(it.plugin.identity.pluginId, it.module.id)
                }
                val runPaths = workspace.runPaths()
                val contexts = PluginRuntimeContextFactory(loaded, environment, runPaths)
                val services = PluginServiceRuntime(pluginSet, modules, contexts).also(opened::add)
                val extensions = PluginExtensionRuntime(pluginSet, modules, contexts).also(opened::add)
                contexts.extensions = extensions::view
                contexts.services = services::view
                val admission = OperationRuntimeAdmission(modules, services, extensions, contexts)
                val expected = admission.runtime(workspace.operation.surfaceId)
                val operation = requireNotNull(expected.descriptor.operations.singleOrNull {
                    it.ref == workspace.operation
                }) { "materialized primary operation is not admitted" }
                require(operation.requestType == workspace.requestType) {
                    "materialized request type differs from the frozen run"
                }
                require(operation.successValueType == workspace.successValueType) {
                    "materialized success type differs from the frozen run"
                }
                val runScope = services.openScope(ServiceScope.RUN_SESSION).also(opened::add)
                val decoderOwner = ConfigurationDecoderOwner(admitConfigurationDecoders(
                    workspace,
                    modules,
                    extensions,
                    contexts,
                    runScope,
                ))
                opened.add(decoderOwner)
                val resources = FrozenRunResources(workspace, modules, decoderOwner.decoders)
                val registry = OperationRegistryImpl(admission, runScope, resources).also(opened::add)
                opened.remove(decoderOwner)
                return PluginRunRuntime(
                    workspace,
                    pluginSet,
                    modules,
                    services,
                    extensions,
                    runScope,
                    registry,
                    decoderOwner.decoders,
                )
            } catch (error: Throwable) {
                opened.asReversed().forEach { owner ->
                    try {
                        owner.close()
                    } catch (cleanup: Throwable) {
                        error.addSuppressed(cleanup)
                    }
                }
                throw error
            }
        }
    }
}

private data class AdmittedRunDecoder(
    val typeId: ConfigurationTypeId,
    val documentClass: kotlin.reflect.KClass<out ConfigurationDocument>,
    val decoder: ConfigurationRunDecoder<out ConfigurationDocument>,
)

private class ConfigurationDecoderOwner(
    val decoders: List<AdmittedRunDecoder>,
) : AutoCloseable {
    override fun close() {
        val failures = ArrayList<Throwable>()
        decoders.asReversed().forEach { decoder ->
            try {
                decoder.decoder.close()
            } catch (failure: Throwable) {
                failures += failure
            }
        }
        if (failures.isNotEmpty()) {
            val first = failures.removeAt(0)
            failures.forEach(first::addSuppressed)
            throw first
        }
    }
}

private fun admitConfigurationDecoders(
    workspace: MaterializedRunWorkspace,
    modules: PluginModuleRuntime,
    extensions: PluginExtensionRuntime,
    contexts: PluginRuntimeContextFactory,
    runScope: ScopedServiceContainer,
): List<AdmittedRunDecoder> {
    val requiredTypes = workspace.configurations.associateBy { it.ref.typeId }
    val admitted = ArrayList<AdmittedRunDecoder>()
    extensions.coreContributions("ghostlock.configurationRepository").forEach { contribution ->
        val moduleId = RuntimeModuleId(contribution.owner.plugin.identity.pluginId, contribution.owner.module.id)
        val properties = contribution.properties as? com.ghostlock.plugin.core.v2.ConfigurationRepositoryBeanModel
            ?: error("configuration repository contribution has invalid properties")
        val typeId = ConfigurationTypeId(moduleId.pluginId, contribution.model.id)
        val frozen = requiredTypes[typeId] ?: return@forEach
        val className = requireNotNull(contribution.model.implementationClass) {
            "configuration repository has no factory implementation"
        }
        val factoryClass = modules.requireOwnedClass(moduleId, className)
        require(ConfigurationRepositoryFactory::class.java.isAssignableFrom(factoryClass)) {
            "configuration repository factory does not implement ConfigurationRepositoryFactory"
        }
        require(properties.documentClass == frozen.valueType.className) {
            "configuration repository document class differs from the frozen run type"
        }
        val constructor = factoryClass.constructors.singleOrNull {
            Modifier.isPublic(it.modifiers) && it.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
        } ?: error("configuration repository factory must have one public (PluginContext) constructor")
        val identity = contribution.exactRef()
        val pluginContext = contexts.context(moduleId, runScope.runtimeScope)
        val factory = constructor.newInstance(pluginContext) as ConfigurationRepositoryFactory<*>
        require(factory.typeId == typeId) { "configuration repository factory type id differs from its contribution" }
        require(factory.documentClass.java.name == properties.documentClass) {
            "configuration repository factory document class differs from its manifest"
        }
        val decodeContext = object : ConfigurationRunDecodeContext {
            override val identity: ExactExtensionRef = identity
            override val plugin: PluginContext = pluginContext
            override fun snapshot(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot? {
                val entry = requiredTypes[ref.typeId] ?: return null
                if (entry.ref != ref) return null
                return FrozenConfigurationSnapshot(entry.ref, Files.readAllBytes(entry.path))
            }
        }
        val decoder = factory.createRunDecoder(decodeContext)
        require(decoder.typeId == typeId) { "configuration run decoder type id differs from its factory" }
        require(decoder.documentClass.java === factory.documentClass.java) {
            "configuration run decoder document class differs from its factory"
        }
        @Suppress("UNCHECKED_CAST")
        admitted += AdmittedRunDecoder(
            typeId,
            factory.documentClass as kotlin.reflect.KClass<out ConfigurationDocument>,
            decoder as ConfigurationRunDecoder<out ConfigurationDocument>,
        )
    }
    require(admitted.map(AdmittedRunDecoder::typeId).toSet().size == admitted.size) {
        "configuration repository run decoder types must be unique"
    }
    require(admitted.map(AdmittedRunDecoder::typeId).containsAll(requiredTypes.keys)) {
        "configuration repository run decoder is missing for a frozen input"
    }
    return java.util.List.copyOf(admitted)
}

private class FrozenRunResources(
    private val workspace: MaterializedRunWorkspace,
    private val modules: PluginModuleRuntime,
    decoders: List<AdmittedRunDecoder>,
) : RunResources {
    override val executionDomain: ExecutionDomain = workspace.executionDomain
    private val configurationsByRecord = workspace.configurations.associateBy { it.ref.recordId }
    private val artifactsById = workspace.artifacts.associateBy { it.ref.id }
    private val decodedConfigurations = LinkedHashMap<com.ghostlock.plugin.api.v2.ConfigurationRecordId, Any>()

    init {
        val decoderByType = decoders.associateBy(AdmittedRunDecoder::typeId)
        workspace.configurations.forEach { frozen ->
            val decoder = requireNotNull(decoderByType[frozen.ref.typeId]) {
                "configuration repository decoder is not admitted for ${frozen.ref.typeId}"
            }
            require(decoder.documentClass.java.name == frozen.valueType.className) {
                "configuration document class differs from the frozen run type"
            }
            val exactClass = modules.loader(frozen.valueType.pluginId, frozen.valueType.moduleId)
                .loadClass(frozen.valueType.className)
            require(exactClass === decoder.documentClass.java) {
                "configuration document class has the wrong runtime owner"
            }
            val decoded = decoder.decoder.decode(
                FrozenConfigurationSnapshot(frozen.ref, Files.readAllBytes(frozen.path)),
            )
            require(exactClass.isInstance(decoded)) { "configuration decoder returned the wrong document class" }
            require(decodedConfigurations.put(frozen.ref.recordId, decoded) == null) {
                "configuration record was frozen more than once"
            }
        }
    }

    override fun checkConfiguration(ref: ConfigurationRef<*>, expectedValueType: PluginTypeId): FrozenRefStatus {
        val frozen = configurationsByRecord[ref.recordId] ?: return FrozenRefStatus.MISSING
        if (frozen.ref.typeId != ref.typeId || frozen.valueType != expectedValueType) return FrozenRefStatus.TYPE_MISMATCH
        if (frozen.ref.revision != ref.revision) return FrozenRefStatus.REVISION_MISMATCH
        if (frozen.ref.payloadDigest != ref.payloadDigest) return FrozenRefStatus.DIGEST_MISMATCH
        return FrozenRefStatus.MATCH
    }

    override fun checkArtifact(ref: ArtifactRef): FrozenRefStatus {
        val frozen = artifactsById[ref.id] ?: return FrozenRefStatus.MISSING
        if (frozen.ref.kind != ref.kind) return FrozenRefStatus.TYPE_MISMATCH
        if (frozen.ref.digest != ref.digest) return FrozenRefStatus.DIGEST_MISMATCH
        return FrozenRefStatus.MATCH
    }

    override fun <T : ConfigurationDocument> configuration(ref: ConfigurationRef<T>): T {
        val frozen = requireNotNull(configurationsByRecord[ref.recordId]) { "configuration is not frozen" }
        require(checkConfiguration(ref, frozen.valueType) == FrozenRefStatus.MATCH) {
            "configuration ref differs from the frozen input"
        }
        @Suppress("UNCHECKED_CAST")
        val value = requireNotNull(decodedConfigurations[ref.recordId]) { "configuration was not predecoded" } as T
        val exactClass = modules.loader(frozen.valueType.pluginId, frozen.valueType.moduleId)
            .loadClass(frozen.valueType.className)
        require(exactClass.isInstance(value)) { "configuration value has the wrong runtime owner" }
        return value
    }

    override fun artifact(ref: ArtifactRef): RunArtifact {
        val frozen = requireNotNull(artifactsById[ref.id]) { "artifact is not frozen" }
        require(checkArtifact(ref) == FrozenRefStatus.MATCH) { "artifact ref differs from the frozen input" }
        return object : RunArtifact {
            override val ref: ArtifactRef = frozen.ref
            override val verifiedPath: String = frozen.path.toString()
        }
    }
}

private fun MaterializedRunWorkspace.toPluginSet(): PluginSet {
    val installedByIdentity = plugins.associateBy { it.identity }
    val order = modules.map { frozen ->
        val installed = requireNotNull(installedByIdentity[frozen.plugin])
        val sourceModel = installed.admitted.manifest.modules.singleOrNull { it.id == frozen.id.moduleId }
            ?: error("materialized module is absent from its manifest")
        require(sourceModel == frozen.model) { "materialized module declaration differs from the frozen closure" }
        LoadedPluginModule(installed, sourceModel)
    }
    val loadedPlugins = order.map { it.plugin }.distinctBy { it.identity }.map { installed ->
        LoadedPlugin(installed, order.filter { it.plugin.identity == installed.identity }.map { it.module })
    }
    val reverse = linkedMapOf<String, MutableSet<String>>()
    order.forEach { loaded ->
        loaded.module.dependencies.forEach { dependency ->
            if (dependency.pluginId != loaded.plugin.identity.pluginId) {
                reverse.getOrPut(dependency.pluginId, ::linkedSetOf) += loaded.plugin.identity.pluginId
            }
        }
    }
    val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        .retain(loadedPlugins.map { it.installed.directory })
    return PluginSet(loadedPlugins, order, reverse.mapValues { it.value.toSet() }, retention)
}

private fun MaterializedRunWorkspace.runPaths(): Map<RuntimeModuleId, PluginPaths> = modules.associate { frozen ->
    val libraries = frozen.model.nativeLibraries.associate { native ->
        native.logicalName to requireNotNull(files[fileId(frozen.plugin, native.path)]) {
            "materialized native library is missing: ${native.logicalName}"
        }
    }
    frozen.id to VerifiedPluginPaths(libraries)
}

private class VerifiedPluginPaths(libraries: Map<String, Path>) : PluginPaths {
    private val libraries = Collections.unmodifiableMap(libraries.toMap())

    override fun nativeLibrary(logicalName: String): Path =
        requireNotNull(libraries[logicalName]) { "native library is not declared by this module: $logicalName" }
}

private fun closeWithFact(ownerName: String, owner: AutoCloseable, facts: MutableList<RunCleanupFact>) {
    try {
        owner.close()
        facts += RunCleanupFact(ownerName, true, null)
    } catch (error: Throwable) {
        facts += RunCleanupFact(ownerName, false, safeRunDetail(error))
    }
}

private fun safeRunDetail(error: Throwable): String =
    runCatching { error.message }.getOrNull()?.takeIf(String::isNotBlank) ?: error::class.java.name
