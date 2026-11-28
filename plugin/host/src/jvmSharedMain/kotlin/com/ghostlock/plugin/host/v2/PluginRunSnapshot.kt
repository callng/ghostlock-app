package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ArtifactSnapshot
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationSnapshot
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.OperationRequestEncoder
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.OperationValue
import com.ghostlock.plugin.api.v2.PluginTypeId
import com.ghostlock.plugin.core.v2.BackendExtensionBeanModel
import com.ghostlock.plugin.core.v2.ModuleModel
import com.ghostlock.plugin.core.v2.OperationRefModel
import com.ghostlock.plugin.ui.v2.BackendRunDraft
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

enum class PluginRunKind {
    BACKEND_PRIMARY,
    PREPARATION_CHILD,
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
    val snapshot: ConfigurationSnapshot,
    val valueType: PluginTypeId,
)

internal data class FrozenRunConfigurationSource(
    val snapshot: ConfigurationSnapshot,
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
    suspend fun freezeBackend(
        uiHost: PluginUiHost,
        session: BackendPluginUiSession,
    ): FrozenRunSnapshot = uiHost.withBackendDraft(session) { entry, draft ->
        require(uiHost.dataRuntime === dataRuntime) { "backend UI and run coordinator use different data runtimes" }
        freezeBackend(entry.exactRef, draft)
    }

    internal suspend fun freezeBackend(
        backend: ExactExtensionRef,
        draft: BackendRunDraft,
    ): FrozenRunSnapshot {
        val contribution = source.extensions.requireCoreContribution(backend)
        require(contribution.model.point == BACKEND_POINT) { "run caller is not a backend extension" }
        val bean = contribution.properties as BackendExtensionBeanModel
        val operation = bean.primaryRunOperation.toApi()
        require(bean.operationSurfaceIds.any {
            it.pluginId == operation.surfaceId.pluginId && it.localId == operation.surfaceId.localId
        }) { "backend primary operation surface is not declared by the backend" }
        val admitted = source.operations.runtime(operation.surfaceId)
        val operationDescriptor = requireNotNull(admitted.descriptor.operations.singleOrNull { it.ref == operation }) {
            "backend primary operation is not admitted"
        }
        require(draft.executionDomain in operationDescriptor.domains) {
            "backend primary operation is unavailable in ${draft.executionDomain}"
        }
        requireProviderVisible(contribution.owner, admitted.owner)
        val encoder = admitted.requestEncoderConstructor.newInstance() as OperationRequestEncoder
        val encoded = encoder.encode(operation, draft.typedInput)
        require(encoded.operation == operation) { "request encoder changed the operation identity" }
        requireExactRefs("configuration", draft.configurations, encoded.configurationRefs)
        requireExactRefs("artifact", draft.artifacts, encoded.artifactRefs)
        return freeze(
            kind = PluginRunKind.BACKEND_PRIMARY,
            caller = backend,
            executionDomain = draft.executionDomain,
            operation = operation,
            requestType = operationDescriptor.requestType,
            successValueType = operationDescriptor.successValueType,
            request = encoded.value,
            root = admitted.owner,
            configurationRefs = encoded.configurationRefs,
            artifactRefs = encoded.artifactRefs,
        )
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

    internal fun startPreparationChild(
        tool: ExactExtensionRef,
        executionDomain: ExecutionDomain,
        call: com.ghostlock.plugin.api.v2.OperationCall,
        configurationInputs: List<FrozenPreparationConfiguration>,
        artifactInputs: List<ArtifactSnapshot>,
    ): PluginRunSession {
        val contribution = source.extensions.requireCoreContribution(tool)
        require(contribution.model.point == PREPARATION_TOOL_POINT) { "child caller is not a preparation tool" }
        val admitted = source.operations.runtime(call.ref.surfaceId)
        val descriptor = requireNotNull(admitted.descriptor.operations.singleOrNull { it.ref == call.ref }) {
            "preparation child operation is not admitted"
        }
        require(executionDomain in descriptor.domains) {
            "preparation child operation is unavailable in $executionDomain"
        }
        requireProviderVisible(contribution.owner, admitted.owner)
        if (executionDomain != ExecutionDomain.HOST) throw LocalRunRouteUnavailableException(executionDomain)
        val configurations = configurationInputs.map { frozen ->
            val owner = source.modules.ownerOf(frozen.type.type.valueClass.java)
            FrozenRunConfiguration(
                ConfigurationSnapshot(frozen.ref, RUN_CONFIGURATION_MEDIA_TYPE, frozen.bytes),
                PluginTypeId(owner.pluginId, owner.moduleId, frozen.type.type.valueClass.java.name),
            )
        }
        val artifacts = artifactInputs.map(::BorrowedArtifactSnapshot)
        val snapshot = freezePrepared(
            kind = PluginRunKind.PREPARATION_CHILD,
            caller = tool,
            executionDomain = executionDomain,
            operation = call.ref,
            requestType = descriptor.requestType,
            successValueType = descriptor.successValueType,
            request = call.request,
            root = admitted.owner,
            configurations = configurations,
            artifacts = artifacts,
        )
        return start(snapshot)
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

private const val BACKEND_POINT = "ghostlock.backend"
private const val PREPARATION_TOOL_POINT = "ghostlock.preparationTool"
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
