package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ArtifactSnapshot
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationSelectionRequest
import com.ghostlock.plugin.api.v2.ConfigurationSelectionResult
import com.ghostlock.plugin.api.v2.FrozenConfigurationSnapshot
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.OperationRequestEncoder
import com.ghostlock.plugin.api.v2.OperationClient
import com.ghostlock.plugin.api.v2.OperationExecutor
import com.ghostlock.plugin.api.v2.RootRequestBinder
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationCall
import com.ghostlock.plugin.api.v2.OperationCallResult
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.OperationValue
import com.ghostlock.plugin.api.v2.PluginTypeId
import com.ghostlock.plugin.core.v2.ConsumerExtensionBeanModel
import com.ghostlock.plugin.core.v2.ModuleModel
import com.ghostlock.plugin.core.v2.OperationRefModel
import com.ghostlock.plugin.api.v2.RequestSlotId
import com.ghostlock.plugin.api.v2.SelectedSourceInput
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.coroutines.flow.first

enum class PluginRunKind {
    CONSUMER_ROOT,
    SOURCE_TOOL_CHILD,
}

enum class FrozenRunFileRole {
    MANIFEST,
    CODE,
    NATIVE,
    RESOURCE,
    I18N,
}

data class FrozenRunModule(
    val id: RuntimeModuleId,
    val plugin: PluginPackageIdentity,
    val model: ModuleModel,
    val fileIds: List<String>,
)

data class FrozenRunFile(
    val id: String,
    val plugin: PluginPackageIdentity,
    val relativePath: String,
    val role: FrozenRunFileRole,
    val size: Long,
    val sha256: String,
    internal val source: Path,
)

data class FrozenRunConfiguration(
    val snapshot: FrozenConfigurationSnapshot,
    val valueType: PluginTypeId,
)

internal data class FrozenRunConfigurationSource(
    val snapshot: FrozenConfigurationSnapshot,
    val valueType: PluginTypeId,
)

class FrozenRunSnapshot internal constructor(
    val runId: String,
    val hostApiMajor: Int,
    val hostApiMinor: Int,
    val kind: PluginRunKind,
    val caller: ExactExtensionRef,
    val executionDomain: ExecutionDomain,
    val operation: OperationRef,
    val requestType: OperationType,
    val successValueType: OperationType,
    val request: OperationValue,
    modules: List<FrozenRunModule>,
    files: List<FrozenRunFile>,
    configurations: List<FrozenRunConfiguration>,
    artifacts: List<ArtifactSnapshot>,
    private var directoryRetention: RetainedInstalledDirectories?,
) : AutoCloseable {
    val modules: List<FrozenRunModule> = java.util.List.copyOf(modules)
    val files: List<FrozenRunFile> = java.util.List.copyOf(files)
    val configurations: List<FrozenRunConfiguration> = java.util.List.copyOf(configurations)
    val artifacts: List<ArtifactSnapshot> = java.util.List.copyOf(artifacts)
    private var state = FrozenSnapshotState.AVAILABLE

    init {
        require(this.modules.isNotEmpty()) { "run module closure must not be empty" }
        require(this.modules.any { it.id.pluginId == operation.surfaceId.pluginId }) {
            "operation provider must be present in the run closure"
        }
        require(this.files.map(FrozenRunFile::id).toSet().size == this.files.size) { "run file ids must be unique" }
        require(this.configurations.map { it.snapshot.ref }.toSet().size == this.configurations.size) {
            "run configuration refs must be unique"
        }
        require(this.artifacts.map(ArtifactSnapshot::ref).toSet().size == this.artifacts.size) {
            "run artifact refs must be unique"
        }
    }

    @Synchronized
    internal fun transferToMaterializer(): FrozenRunOwners {
        check(state == FrozenSnapshotState.AVAILABLE) { "run snapshot is no longer available" }
        state = FrozenSnapshotState.TRANSFERRED
        return FrozenRunOwners(
            requireNotNull(directoryRetention).also { directoryRetention = null },
            artifacts,
        )
    }

    @Synchronized
    override fun close() {
        if (state != FrozenSnapshotState.AVAILABLE) return
        state = FrozenSnapshotState.CLOSED
        val failures = ArrayList<Throwable>()
        artifacts.asReversed().forEach { closeRunOwner(it, failures) }
        directoryRetention?.let { closeRunOwner(it, failures) }
        directoryRetention = null
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("run snapshot cleanup failed", failures)
    }
}

internal class FrozenRunOwners(
    private val directories: RetainedInstalledDirectories,
    private val artifacts: List<ArtifactSnapshot>,
) : AutoCloseable {
    private var closed = false

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val failures = ArrayList<Throwable>()
        artifacts.asReversed().forEach { closeRunOwner(it, failures) }
        closeRunOwner(directories, failures)
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("run source owner cleanup failed", failures)
    }
}

private enum class FrozenSnapshotState { AVAILABLE, TRANSFERRED, CLOSED }

class PluginRunCoordinator internal constructor(
    private val source: PluginRuntimeSet,
    private val dataRuntime: PluginDataRuntime,
    private val workspaceRoot: Path,
    private val classLoaders: ModuleClassLoaderFactory,
    private val environment: PluginRuntimeEnvironment,
    private val hostApiMajor: Int,
    private val hostApiMinor: Int,
) {
    suspend fun freezeConsumer(
        uiHost: PluginUiHost,
        session: ConsumerPluginUiSession,
        selectedSources: Map<RequestSlotId, SelectedSourceInput>,
        executionDomain: ExecutionDomain,
    ): FrozenRunSnapshot {
        require(uiHost.dataRuntime === dataRuntime) { "backend UI and run coordinator use different data runtimes" }
        require(session.entry.role == PluginUiRole.CONSUMER) { "run caller is not a Consumer session" }
        val contribution = source.extensions.requireCoreContribution(session.entry.exactRef)
        require(contribution.model.point == CONSUMER_POINT) { "run caller is not a Consumer" }
        val bean = contribution.properties as ConsumerExtensionBeanModel
        val operation = bean.rootOperation.toApi()
        require(bean.operationSurfaceIds.any {
            it.pluginId == operation.surfaceId.pluginId && it.localId == operation.surfaceId.localId
        }) { "Consumer root operation surface is not declared by the Consumer" }
        val admitted = source.operations.runtime(operation.surfaceId)
        val operationDescriptor = requireNotNull(admitted.descriptor.operations.singleOrNull { it.ref == operation }) {
            "Consumer root operation is not admitted"
        }
        require(executionDomain in operationDescriptor.domains) {
            "Consumer root operation is unavailable in $executionDomain"
        }
        requireProviderVisible(contribution.owner, admitted.owner)
        val slotIds = operationDescriptor.requestSlots.mapTo(linkedSetOf()) { RequestSlotId(it.id) }
        require(selectedSources.keys.all { it in slotIds }) { "selected source contains an unknown request slot" }
        operationDescriptor.requestSlots.filter { it.required }.forEach { slot ->
            require(RequestSlotId(slot.id) in selectedSources) { "required request slot ${slot.id} is empty" }
        }
        validateSelectedSources(operationDescriptor.requestSlots, selectedSources)
        val encoder = admitted.requestEncoderConstructor.newInstance() as OperationRequestEncoder
        val request = session.request(selectedSources)
        @Suppress("UNCHECKED_CAST")
        val binder = encoder.requestBinder(operation) as? RootRequestBinder<Any>
            ?: error("Consumer root operation has no generated RootRequestBinder")
        val encoded = binder.encode(request)
        require(encoded.operation == operation) { "request encoder changed the operation identity" }
        return freeze(
            kind = PluginRunKind.CONSUMER_ROOT,
            caller = session.entry.exactRef,
            executionDomain = executionDomain,
            operation = operation,
            requestType = operationDescriptor.requestType,
            successValueType = operationDescriptor.successValueType,
            request = encoded.value,
            root = admitted.owner,
            configurationRefs = encoded.configurationRefs,
            artifactRefs = encoded.artifactRefs,
        )
    }

    private suspend fun validateSelectedSources(
        slots: List<com.ghostlock.plugin.api.v2.RequestSlotDescriptor>,
        selectedSources: Map<RequestSlotId, SelectedSourceInput>,
    ) {
        val slotsById = slots.associateBy { RequestSlotId(it.id) }
        selectedSources.forEach { (slotId, input) ->
            val slot = requireNotNull(slotsById[slotId]) { "selected source contains an unknown request slot" }
            when (val type = slot.type) {
                is OperationType.ConfigurationRefType -> {
                    val selected = input as? SelectedSourceInput.Configuration
                        ?: error("request slot ${slot.id} requires a configuration ref")
                    val ref = selected.ref
                    require(ref.typeId.ownerPluginId == type.valueType.pluginId) {
                        "configuration ref owner differs from request slot ${slot.id}"
                    }
                    val repository = dataRuntime.configurationRepository(ref.typeId)
                    val owner = source.modules.ownerOf(repository.documentClass.java)
                    require(repository.documentClass.java.name == type.valueType.className &&
                        owner.pluginId == type.valueType.pluginId && owner.moduleId == type.valueType.moduleId) {
                        "configuration repository owner differs from request slot ${slot.id}"
                    }
                    when (val resolution = repository.resolve(ConfigurationSelectionRequest.Pinned(ref))) {
                        is ConfigurationSelectionResult.Selected -> require(resolution.ref == ref) {
                            "configuration repository resolved another ref for request slot ${slot.id}"
                        }
                        is ConfigurationSelectionResult.Blocked -> error(resolution.message)
                        is ConfigurationSelectionResult.NeedsChoice -> error("configuration ref for request slot ${slot.id} needs a choice")
                        ConfigurationSelectionResult.NoCandidate -> error("configuration ref for request slot ${slot.id} is unavailable")
                    }
                }
                is OperationType.ArtifactRefType -> {
                    val selected = input as? SelectedSourceInput.Artifact
                        ?: error("request slot ${slot.id} requires an artifact ref")
                    require(selected.ref.kind == slot.artifactKind) {
                        "artifact kind differs from request slot ${slot.id}"
                    }
                    require(dataRuntime.artifacts.observe(slot.artifactKind).first().any {
                        it.ref == selected.ref && it.available
                    }) { "artifact ref for request slot ${slot.id} is unavailable" }
                }
                else -> error("request slot ${slot.id} has an unsupported generated type")
            }
        }
    }

    fun materializer(): LocalRunMaterializer = LocalRunMaterializer(workspaceRoot)

    fun start(snapshot: FrozenRunSnapshot): PluginRunSession {
        val workspace = materializer().materialize(snapshot)
        return try {
            PluginRunRuntime.open(workspace, classLoaders, environment).start()
        } catch (error: Throwable) {
            try {
                workspace.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    internal fun sourceOperationExecutor(
        source: ExactExtensionRef,
        allowedDomains: Set<ExecutionDomain>,
    ): OperationExecutor = object : OperationExecutor, AutoCloseable {
        private var closed = false
        private val childSessions = LinkedHashSet<PluginRunSession>()

        override suspend fun <Q : Any, R : Any> execute(
            client: OperationClient<Q, R>,
            request: Q,
            executionDomain: ExecutionDomain,
        ): OperationOutcome<R> {
            check(!synchronized(this) { closed }) { "source operation executor is closed" }
            if (executionDomain !in allowedDomains) {
                return OperationOutcome.Refused("operation.domain.mismatch", "operation is unavailable to this source")
            }
            val sourceContribution = try {
                this@PluginRunCoordinator.source.extensions.requireCoreContribution(source)
            } catch (_: RuntimeException) {
                return OperationOutcome.Refused("operation.source.unavailable", "source contribution is unavailable")
            }
            val operation = client.ref
            val admitted = this@PluginRunCoordinator.source.operations.runtimeOrNull(operation.surfaceId)
                ?: return OperationOutcome.Refused("operation.missing", "tool operation is not admitted")
            val descriptor = admitted.descriptor.operations.singleOrNull { it.ref == operation }
                ?: return OperationOutcome.Refused("operation.missing", "tool operation is not admitted")
            val isConsumerRoot = this@PluginRunCoordinator.source.extensions
                .coreContributions(CONSUMER_POINT)
                .any { (it.properties as ConsumerExtensionBeanModel).rootOperation.toApi() == operation }
            if (isConsumerRoot) {
                return OperationOutcome.Refused("operation.root.not_allowed", "Consumer root operations cannot be called by a source")
            }
            if (executionDomain !in descriptor.domains) {
                return OperationOutcome.Refused("operation.domain.mismatch", "tool operation is unavailable in this domain")
            }
            try {
                requireProviderVisible(sourceContribution.owner, admitted.owner)
            } catch (_: IllegalArgumentException) {
                return OperationOutcome.Refused("operation.provider.unavailable", "tool operation is not visible to this source")
            }
            val generatedClient = this@PluginRunCoordinator.source.operations.generatedClient(operation)
                ?: return OperationOutcome.Refused("operation.client.invalid", "tool operation has no generated client")
            if (generatedClient.javaClass !== client.javaClass || generatedClient.ref != operation) {
                return OperationOutcome.Refused("operation.client.invalid", "tool client is not the generated client for this operation")
            }
            @Suppress("UNCHECKED_CAST")
            val exactClient = generatedClient as OperationClient<Q, R>
            val encoded = try {
                exactClient.encode(request)
            } catch (_: RuntimeException) {
                return OperationOutcome.Refused("operation.request.invalid", "tool operation request is invalid")
            }
            if (encoded.operation != operation) {
                return OperationOutcome.Refused("operation.request.invalid", "tool client changed the operation identity")
            }
            val snapshot = try {
                freeze(
                    PluginRunKind.SOURCE_TOOL_CHILD,
                    source,
                    executionDomain,
                    operation,
                    descriptor.requestType,
                    descriptor.successValueType,
                    encoded.value,
                    admitted.owner,
                    encoded.configurationRefs,
                    encoded.artifactRefs,
                )
            } catch (_: RuntimeException) {
                return OperationOutcome.Refused("operation.request.resources-invalid", "tool request resources are invalid")
            }
            val session = try {
                start(snapshot)
            } catch (_: RuntimeException) {
                return OperationOutcome.Refused("operation.run.unavailable", "tool operation could not be started")
            }
            synchronized(this) {
                if (closed) {
                    session.close()
                    return OperationOutcome.Cancelled(com.ghostlock.plugin.api.v2.ExternalEffectState.NONE)
                }
                childSessions += session
            }
            return try {
                val terminal = session.await()
                val result = terminal.primaryOutcome ?: OperationOutcome.Unknown(
                    "operation.result.missing",
                    "tool operation returned no result",
                    com.ghostlock.plugin.api.v2.ExternalEffectState.UNKNOWN,
                )
                exactClient.decode(result)
            } finally {
                session.close()
                synchronized(this) { childSessions.remove(session) }
            }
        }

        override fun close() {
            val sessions = synchronized(this) {
                if (closed) return
                closed = true
                childSessions.toList()
            }
            sessions.forEach(PluginRunSession::close)
        }
    }

    private suspend fun freeze(
        kind: PluginRunKind,
        caller: ExactExtensionRef,
        executionDomain: ExecutionDomain,
        operation: OperationRef,
        requestType: OperationType,
        successValueType: OperationType,
        request: OperationValue,
        root: RuntimeModuleId,
        configurationRefs: List<ConfigurationRef<*>>,
        artifactRefs: List<ArtifactRef>,
    ): FrozenRunSnapshot {
        val artifacts = ArrayList<ArtifactSnapshot>()
        var delegatedCleanup = false
        try {
            val configurations = configurationRefs.map { ref ->
                dataRuntime.freezeRunConfiguration(ref).let { FrozenRunConfiguration(it.snapshot, it.valueType) }
            }
            artifactRefs.forEach { ref -> artifacts += dataRuntime.freezeRunArtifact(ref) }
            delegatedCleanup = true
            return freezePrepared(
                kind,
                caller,
                executionDomain,
                operation,
                requestType,
                successValueType,
                request,
                root,
                configurations,
                artifacts,
            )
        } catch (error: Throwable) {
            if (!delegatedCleanup) {
                artifacts.asReversed().forEach { artifact ->
                    try {
                        artifact.close()
                    } catch (cleanup: Throwable) {
                        error.addSuppressed(cleanup)
                    }
                }
            }
            throw error
        }
    }

    private fun freezePrepared(
        kind: PluginRunKind,
        caller: ExactExtensionRef,
        executionDomain: ExecutionDomain,
        operation: OperationRef,
        requestType: OperationType,
        successValueType: OperationType,
        request: OperationValue,
        root: RuntimeModuleId,
        configurations: List<FrozenRunConfiguration>,
        artifacts: List<ArtifactSnapshot>,
    ): FrozenRunSnapshot {
        val closure = moduleClosure(root)
        val plugins = closure.map { it.plugin }.distinctBy { it.identity }
        val retention = source.pluginSet.retainInstalledDirectories(plugins.map { it.directory })
        try {
            val (modules, files) = freezeModuleFiles(closure)
            return FrozenRunSnapshot(
                runId = java.util.UUID.randomUUID().toString(),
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
                artifacts = artifacts,
                directoryRetention = retention,
            )
        } catch (error: Throwable) {
            artifacts.asReversed().forEach { artifact ->
                try {
                    artifact.close()
                } catch (cleanup: Throwable) {
                    error.addSuppressed(cleanup)
                }
            }
            try {
                retention.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    private fun moduleClosure(root: RuntimeModuleId): List<LoadedPluginModule> {
        val byId = source.pluginSet.moduleOrder.associateBy {
            RuntimeModuleId(it.plugin.identity.pluginId, it.module.id)
        }
        val included = linkedSetOf<RuntimeModuleId>()
        fun include(id: RuntimeModuleId) {
            if (!included.add(id)) return
            val loaded = requireNotNull(byId[id]) { "run module is not loaded: $id" }
            loaded.module.dependencies.forEach { dependency ->
                val dependencyPlugin = source.pluginSet.plugins.singleOrNull {
                    it.installed.identity.pluginId == dependency.pluginId
                } ?: error("run dependency plugin is not loaded: ${dependency.pluginId}")
                include(RuntimeModuleId(
                    dependency.pluginId,
                    dependency.moduleId ?: dependencyPlugin.installed.admitted.manifest.main.id,
                ))
            }
        }
        include(root)
        return source.pluginSet.moduleOrder.filter { RuntimeModuleId(it.plugin.identity.pluginId, it.module.id) in included }
    }

    private fun requireProviderVisible(caller: LoadedPluginModule, provider: RuntimeModuleId) {
        val visible = moduleClosure(RuntimeModuleId(caller.plugin.identity.pluginId, caller.module.id))
            .mapTo(hashSetOf()) { RuntimeModuleId(it.plugin.identity.pluginId, it.module.id) }
        require(provider in visible) { "operation surface provider is not visible to the backend module" }
    }

    private fun freezeModuleFiles(
        closure: List<LoadedPluginModule>,
    ): Pair<List<FrozenRunModule>, List<FrozenRunFile>> {
        val files = linkedMapOf<String, FrozenRunFile>()
        val modules = closure.map { loaded ->
            val plugin = loaded.plugin.identity
            val roles = linkedMapOf<String, FrozenRunFileRole>()
            loaded.module.codeRoots.forEach { roles[it] = FrozenRunFileRole.CODE }
            loaded.module.nativeLibraries.forEach { roles[it.path] = FrozenRunFileRole.NATIVE }
            loaded.module.resources.forEach { roles.putIfAbsent(it.path, FrozenRunFileRole.RESOURCE) }
            loaded.module.i18n.forEach { roles.putIfAbsent(it.path, FrozenRunFileRole.I18N) }
            val fileIds = roles.map { (relative, role) ->
                val declaration = loaded.plugin.admitted.manifest.files.single { it.path == relative }
                val id = fileId(plugin, relative)
                val path = loaded.plugin.directory.resolve(relative).normalize()
                require(path.startsWith(loaded.plugin.directory) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    "run payload is not a regular installed file: $relative"
                }
                val frozen = FrozenRunFile(id, plugin, relative, role, Files.size(path), declaration.sha256, path)
                files[id]?.let { require(it == frozen) { "shared run file declaration differs" } }
                files.putIfAbsent(id, frozen)
                id
            }
            FrozenRunModule(
                RuntimeModuleId(plugin.pluginId, loaded.module.id),
                plugin,
                loaded.module,
                java.util.List.copyOf(fileIds),
            )
        }
        closure.map { it.plugin }.distinctBy { it.identity }.forEach { installed ->
            val relative = "manifest.json"
            val path = installed.directory.resolve(relative)
            val id = fileId(installed.identity, relative)
            files[id] = FrozenRunFile(
                id,
                installed.identity,
                relative,
                FrozenRunFileRole.MANIFEST,
                Files.size(path),
                runSha256(path),
                path,
            )
        }
        return java.util.List.copyOf(modules) to java.util.List.copyOf(files.values)
    }

    private fun <T> requireExactRefs(label: String, declared: List<T>, encoded: List<T>) {
        require(declared.toSet().size == declared.size) { "$label refs contain duplicates" }
        require(encoded.toSet().size == encoded.size) { "encoded $label refs contain duplicates" }
        require(declared.toSet() == encoded.toSet()) { "$label refs differ from the encoded request" }
    }
}

private fun OperationRefModel.toApi() = OperationRef(
    com.ghostlock.plugin.api.v2.OperationSurfaceId(surfaceId.pluginId, surfaceId.localId),
    com.ghostlock.plugin.api.v2.OperationId(operationId),
)

internal fun fileId(plugin: PluginPackageIdentity, relativePath: String): String =
    "${plugin.pluginId}:${plugin.versionCode}:${plugin.semanticContentRoot}:$relativePath"

private fun closeRunOwner(owner: AutoCloseable, failures: MutableList<Throwable>) {
    try {
        owner.close()
    } catch (error: Throwable) {
        failures += error
    }
}

private const val CONSUMER_POINT = "ghostlock.consumer"
private const val RUN_CONFIGURATION_MEDIA_TYPE = "application/json"

internal class LocalRunRouteUnavailableException(val executionDomain: ExecutionDomain) :
    IllegalStateException("local run route is unavailable for $executionDomain")

private class BorrowedArtifactSnapshot(
    private val delegate: ArtifactSnapshot,
) : ArtifactSnapshot {
    override val ref: ArtifactRef get() = delegate.ref
    override val mediaType: String get() = delegate.mediaType
    override val size: Long get() = delegate.size
    override val digest: String get() = delegate.digest
    override val source: com.ghostlock.plugin.api.v2.ReadablePayload get() = delegate.source
    override fun close() = Unit
}
