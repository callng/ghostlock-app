package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.*
import com.ghostlock.plugin.core.v2.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException

data class PluginDataImportRequest(
    val kind: String,
    val importer: ExactExtensionRef?,
)

data class PluginDataExportRequest(
    val suggestedName: String,
    val mediaType: String,
    val exporter: ExactExtensionRef?,
)

interface PluginDataIo {
    suspend fun openImport(request: PluginDataImportRequest): ArtifactReader?
    suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter?
}

class PluginDataBusyException(message: String) : IllegalStateException(message)

class PluginDataRuntime private constructor(
    internal val owner: PluginRuntimeSet,
    private val root: Path,
    private val extensions: PluginExtensionRuntime,
    private val modules: PluginModuleRuntime,
    private val services: PluginServiceRuntime,
    private val contexts: PluginRuntimeContextFactory,
    private val io: PluginDataIo,
) : AutoCloseable {
    private val catalog: PluginDataCatalog
    private val packageConfigurations = LinkedHashMap<String, Path>()
    private val packageArtifacts = LinkedHashMap<String, Path>()
    private val artifactFlows = HashMap<String, MutableStateFlow<List<ArtifactRecord>>>()
    private val repositories = LinkedHashMap<ConfigurationTypeId, AdmittedConfigurationRepository>()
    private val dataFailures = ArrayList<PluginFailure>()
    private var state = DataRuntimeState.OPEN
    private var activeOperations = 0
    private var activePayloadLeases = 0
    private var runCoordinator: PluginRunCoordinator? = null
    private val publicationLock = Any()
    private val refreshLock = Any()

    val artifacts: ArtifactManager
    internal val configurationStorage: ConfigurationStorage = ConfigurationStorageImpl()

    init {
        createNoFollowDirectories(root, Path.of("objects", "configuration"))
        createNoFollowDirectories(root, Path.of("objects", "artifact"))
        createNoFollowDirectories(root, Path.of("staging"))
        cleanStaging()
        catalog = PluginDataCatalog(root, ::validateStoredConfiguration, ::validateStoredArtifact)
        artifacts = ArtifactManagerImpl()
        isolatePreexistingH4Failures()
        admitConfigurationRepositories()
        projectPackageResources()
        reclaimOrphans()
    }

    fun failures(): List<PluginFailure> = synchronized(this) { extensions.failures() + dataFailures.toList() }

    internal fun configurationRepository(typeId: ConfigurationTypeId): ConfigurationRepository<out ConfigurationDocument> =
        synchronized(this) {
            requireOpen("obtain a configuration repository")
            requireNotNull(repositories[typeId]) { "configuration repository is not admitted: $typeId" }.repository
        }

    internal suspend fun forkConfiguration(
        ref: ConfigurationRef<*>,
    ): ConfigurationCommitResult<ConfigurationDocument> {
        val repository = configurationRepository(ref.typeId)
        @Suppress("UNCHECKED_CAST")
        return (repository as ConfigurationRepository<ConfigurationDocument>).forkAsHost(
            ref as ConfigurationRef<ConfigurationDocument>,
        )
    }

    internal fun acquireUiLease() = acquirePayloadLease()

    internal fun releaseUiLease() = releasePayloadLease()

    internal suspend fun freezeRunConfiguration(ref: ConfigurationRef<*>): FrozenRunConfigurationSource {
        val admitted = synchronized(this) {
            requireOpen("freeze a run configuration")
            requireNotNull(repositories[ref.typeId]) { "configuration repository is not admitted: ${ref.typeId}" }
        }
        val stored = requireNotNull(catalog.configuration(ref.recordId.value)) {
            "configuration record is unavailable"
        }
        stored.requireRunEligible(ref)
        val snapshot = requireNotNull(configurationStorage.read(ref)) { "configuration snapshot is unavailable" }
        require(snapshot.ref == ref) { "configuration storage returned another ref" }
        val documentClass = admitted.repository.documentClass.java
        val typeOwner = modules.ownerOf(documentClass)
        return FrozenRunConfigurationSource(
            snapshot = snapshot,
            valueType = PluginTypeId(typeOwner.pluginId, typeOwner.moduleId, documentClass.name),
        )
    }

    internal suspend fun freezeRunArtifact(ref: ArtifactRef): ArtifactSnapshot = artifacts.snapshot(ref)

    internal fun sourceOperationExecutor(
        source: ExactExtensionRef,
        allowedDomains: Set<ExecutionDomain>,
    ): OperationExecutor = synchronized(this) {
        requireOpen("create a source Tool executor")
        requireNotNull(runCoordinator) { "source Tool child runtime is unavailable" }
    }.sourceOperationExecutor(source, allowedDomains)

    internal fun bindRunCoordinator(coordinator: PluginRunCoordinator) = synchronized(this) {
        requireOpen("bind a run coordinator")
        val current = runCoordinator
        require(current == null || current === coordinator) { "data runtime already has a different run coordinator" }
        runCoordinator = coordinator
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                DataRuntimeState.CLOSED -> return
                DataRuntimeState.CLOSING -> throw PluginDataBusyException("data runtime close is already in progress")
                DataRuntimeState.OPEN -> Unit
            }
            if (activeOperations != 0 || activePayloadLeases != 0) {
                throw PluginDataBusyException(
                    "data runtime has $activeOperations active operation(s) and $activePayloadLeases active lease(s)",
                )
            }
            state = DataRuntimeState.CLOSING
        }
        try {
            closeConfigurationRepositories()
        } catch (error: Throwable) {
            synchronized(this) { state = DataRuntimeState.OPEN }
            throw error
        }
        owner.dataRuntimeClosed(this)
        synchronized(this) { state = DataRuntimeState.CLOSED }
    }

    private fun admitConfigurationRepositories() {
        extensions.coreContributions(CONFIGURATION_REPOSITORY_POINT).forEach { contribution ->
            var scope: ScopedServiceContainer? = null
            var factory: ConfigurationRepositoryFactory<*>? = null
            var repository: ConfigurationRepository<*>? = null
            try {
                val moduleId = contribution.owner.dataRuntimeId()
                val properties = contribution.properties as? ConfigurationRepositoryBeanModel
                    ?: error("configuration repository contribution has invalid properties")
                val typeId = ConfigurationTypeId(moduleId.pluginId, contribution.model.id)
                val implementationName = requireNotNull(contribution.model.implementationClass)
                val implementation = modules.requireOwnedClass(moduleId, implementationName)
                require(ConfigurationRepositoryFactory::class.java.isAssignableFrom(implementation)) {
                    "$implementationName does not implement ConfigurationRepositoryFactory"
                }
                val constructors = implementation.constructors.filter { constructor ->
                    java.lang.reflect.Modifier.isPublic(constructor.modifiers) &&
                        constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
                }
                require(constructors.size == 1 && implementation.constructors.size == 1) {
                    "$implementationName must have exactly one public (PluginContext) constructor"
                }
                scope = services.openScope(ServiceScope.PLUGIN)
                val plugin = contexts.context(moduleId, scope.runtimeScope)
                factory = constructors.single().newInstance(plugin) as ConfigurationRepositoryFactory<*>
                require(factory.typeId == typeId) { "configuration repository factory type id differs from its contribution" }
                val exactDocument = modules.requireOwnedClass(moduleId, properties.documentClass)
                require(ConfigurationDocument::class.java.isAssignableFrom(exactDocument)) {
                    "configuration repository document class does not implement ConfigurationDocument"
                }
                require(factory.documentClass.java === exactDocument) {
                    "configuration repository factory document class differs from its manifest"
                }
                val context = object : ConfigurationRepositoryContext {
                    override val identity = contribution.exactRef()
                    override val plugin = plugin
                    override val storage = configurationStorage
                    override val artifacts = this@PluginDataRuntime.artifacts
                    override val nowEpochMillis get() = System.currentTimeMillis()
                }
                repository = factory.createRepository(context)
                require(repository.typeId == typeId) { "configuration repository type id differs from its factory" }
                require(repository.documentClass.java === exactDocument) {
                    "configuration repository document class differs from its factory"
                }
                require(repositories.put(typeId, AdmittedConfigurationRepository(contribution, repository, scope)) == null) {
                    "duplicate configuration repository type $typeId"
                }
                repository = null
                scope = null
            } catch (error: Throwable) {
                try { (repository ?: factory as? AutoCloseable)?.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                try { scope?.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                try {
                    isolateOptional(contribution, error)
                } catch (requiredFailure: Throwable) {
                    try { closeConfigurationRepositories() } catch (cleanup: Throwable) {
                        requiredFailure.addSuppressed(cleanup)
                    }
                    throw requiredFailure
                }
            }
        }
    }

    private fun closeConfigurationRepositories() {
        val failures = ArrayList<Throwable>()
        repositories.values.toList().asReversed().forEach { admitted ->
            try { admitted.repository.close() } catch (error: Throwable) { failures += error }
            try { admitted.scope.close() } catch (error: Throwable) { failures += error }
        }
        repositories.clear()
        if (failures.isNotEmpty()) {
            val first = failures.removeAt(0)
            failures.forEach(first::addSuppressed)
            throw PluginRuntimeCloseException("configuration repository cleanup failed", listOf(first))
        }
    }

    private fun isolatePreexistingH4Failures() {
        extensions.failures().filter { failure -> failure.subject.substringBefore('/') in H4_POINTS }
            .groupBy { failure -> RuntimeModuleId(failure.plugin.id, failure.module.id) }
            .forEach { (moduleId, failures) ->
                H4_POINTS.flatMap(extensions::coreContributions)
                    .filter { it.owner.dataRuntimeId() == moduleId }
                    .forEach(extensions::removeCoreContribution)
                dataFailures += contexts.failure(moduleId, "h4-fragment", PluginFailurePhase.VALIDATE, failures.first())
            }
    }

    private fun projectPackageResources() {
        val contributions = (
            extensions.coreContributions(CONFIGURATION_RESOURCE_POINT) +
                extensions.coreContributions(ARTIFACT_RESOURCE_POINT)
            ).groupBy { it.owner.dataRuntimeId() }
        contributions.values.forEach { moduleContributions ->
            val owner = moduleContributions.first()
            try {
                val configurations = moduleContributions
                    .filter { it.model.point == CONFIGURATION_RESOURCE_POINT }
                    .map(::projectConfigurationResource)
                val artifacts = moduleContributions
                    .filter { it.model.point == ARTIFACT_RESOURCE_POINT }
                    .map(::projectArtifactResource)
                val configurationSnapshot = catalog.configurationSnapshot()
                val artifactSnapshot = catalog.artifactSnapshot()
                val newConfigurations = configurations.filter { (stored, _) -> stored.recordId !in configurationSnapshot }
                val newArtifacts = artifacts.filter { (stored, _) -> stored.artifactId !in artifactSnapshot }
                configurations.filter { (stored, _) -> stored.recordId in configurationSnapshot }.forEach { (stored, _) ->
                    require(configurationSnapshot.getValue(stored.recordId) == stored) { "package metadata changed" }
                }
                artifacts.filter { (stored, _) -> stored.artifactId in artifactSnapshot }.forEach { (stored, _) ->
                    require(artifactSnapshot.getValue(stored.artifactId) == stored) { "package metadata changed" }
                }
                if (newConfigurations.isNotEmpty() || newArtifacts.isNotEmpty()) {
                    catalog.createPackageRecords(newConfigurations.map { it.first }, newArtifacts.map { it.first })
                }
                configurations.forEach { (stored, path) -> packageConfigurations[stored.recordId] = path }
                artifacts.forEach { (stored, path) -> packageArtifacts[stored.artifactId] = path }
            } catch (error: Throwable) {
                isolateOptional(owner, error)
            }
        }
        refreshAll()
    }

    private fun projectConfigurationResource(contribution: CoreRuntimeContribution): Pair<StoredConfiguration, Path> {
        val properties = contribution.properties as ConfigurationResourceBeanModel
        val typeId = properties.configurationTypeId.toApi()
        val admitted = requireNotNull(repositories[typeId]) { "configuration resource repository is not admitted" }.repository
        val resource = contribution.owner.module.resources.single { it.id == properties.resourceId }
        val path = packageResourcePath(contribution, resource)
        val bytes = Files.readAllBytes(path)
        val digest = dataSha256(bytes)
        val ref = ConfigurationRef<Any>(ConfigurationRecordId(packageRecordId(contribution, digest)), typeId, digest, 1)
        val decoded = admitted.decode(FrozenConfigurationSnapshot(ref, bytes))
        require(decoded.javaClass === admitted.documentClass.java) {
            "package configuration decoder returned the wrong document class"
        }
        val resourceRef = PluginResourceRef(contribution.owner.plugin.toApiIdentity(), contribution.owner.module.id, resource.id)
        val stored = StoredConfiguration(
            ref.recordId.value, typeId.ownerPluginId, typeId.localId, digest, properties.displayNameKey,
            "package", originResource = resourceRef.stored(),
        )
        return stored to path
    }

    private fun projectArtifactResource(contribution: CoreRuntimeContribution): Pair<StoredArtifact, Path> {
        val properties = contribution.properties as ArtifactResourceBeanModel
        val resource = contribution.owner.module.resources.single { it.id == properties.resourceId }
        val path = packageResourcePath(contribution, resource)
        val digest = dataSha256(Files.readAllBytes(path))
        val id = packageRecordId(contribution, digest)
        val resourceRef = PluginResourceRef(contribution.owner.plugin.toApiIdentity(), contribution.owner.module.id, resource.id)
        val stored = StoredArtifact(
            id, properties.kind, digest, properties.displayNameKey, properties.mediaType,
            "package", originResource = resourceRef.stored(),
        )
        return stored to path
    }

    private fun packageResourcePath(contribution: CoreRuntimeContribution, resource: ResourceModel): Path {
        val path = contribution.owner.plugin.directory.resolve(resource.path).normalize()
        requireNoFollowFile(contribution.owner.plugin.directory, path)
        return path
    }

    private fun validateStoredConfiguration(record: StoredConfiguration) {
        require(record.recordState in ConfigurationRecordState.entries.map { it.name }) { "configuration record state is invalid" }
        require(record.verification in ConfigurationVerification.entries.map { it.name }) { "configuration verification is invalid" }
        require((record.targetScheme == null) == (record.targetValue == null)) { "configuration target fingerprint is incomplete" }
        require(record.createdAtEpochMillis >= 0 && record.updatedAtEpochMillis >= record.createdAtEpochMillis) {
            "configuration timestamps are invalid"
        }
        record.repositoryMetadata?.let(java.util.Base64.getDecoder()::decode)
        if (record.originKind == "package") return
        val path = root.resolve("objects/configuration/${record.payloadDigest}.json")
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "configuration object is missing" }
        require(dataSha256(Files.readAllBytes(path)) == record.payloadDigest) { "configuration object digest differs" }
    }

    private fun validateStoredArtifact(record: StoredArtifact) {
        if (record.originKind == "package") return
        val path = root.resolve("objects/artifact/${record.payloadDigest}.blob")
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "artifact object is missing" }
        require(dataSha256(Files.readAllBytes(path)) == record.payloadDigest) { "artifact object digest differs" }
    }

    private fun isolateOptional(contribution: CoreRuntimeContribution, error: Throwable): Nothing? {
        if (contribution.owner.module.loading != ModuleLoadingModel.OPTIONAL) throw error
        val moduleId = contribution.owner.dataRuntimeId()
        H4_POINTS.flatMap(extensions::coreContributions)
            .filter { it.owner.dataRuntimeId() == moduleId }
            .forEach(extensions::removeCoreContribution)
        repositories.entries.filter { it.value.contribution.owner.dataRuntimeId() == moduleId }
            .toList().forEach { (typeId, admitted) ->
                repositories.remove(typeId)
                try { admitted.repository.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                try { admitted.scope.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            }
        dataFailures += contexts.failure(moduleId, "h4-fragment", PluginFailurePhase.VALIDATE, error)
        return null
    }

    private inline fun <T> operation(block: () -> T): T {
        synchronized(this) {
            requireOpen("use data runtime")
            activeOperations++
        }
        try {
            return block()
        } finally {
            synchronized(this) { activeOperations-- }
        }
    }

    private suspend fun <T> suspendOperation(block: suspend () -> T): T {
        synchronized(this) {
            requireOpen("use data runtime")
            activeOperations++
        }
        try {
            return block()
        } finally {
            synchronized(this) { activeOperations-- }
        }
    }

    private fun acquirePayloadLease() = synchronized(this) {
        requireOpen("acquire a data payload lease")
        activePayloadLeases++
    }

    private fun releasePayloadLease() {
        val reclaim = synchronized(this) {
            check(activePayloadLeases > 0) { "data payload lease underflow" }
            activePayloadLeases--
            activePayloadLeases == 0 && state == DataRuntimeState.OPEN
        }
        if (reclaim) reclaimOrphans()
    }

    private fun requireOpen(action: String) {
        check(state == DataRuntimeState.OPEN) { "cannot $action after data runtime close begins" }
    }

    private fun configurationPath(record: StoredConfiguration): Path =
        packageConfigurations[record.recordId] ?: root.resolve("objects/configuration/${record.payloadDigest}.json")

    private fun artifactPath(record: StoredArtifact): Path =
        packageArtifacts[record.artifactId] ?: root.resolve("objects/artifact/${record.payloadDigest}.blob")

    private fun readConfiguration(record: StoredConfiguration): ByteArray {
        val path = configurationPath(record)
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "configuration payload is unavailable" }
        return Files.readAllBytes(path).also {
            require(dataSha256(it) == record.payloadDigest) { "configuration digest differs" }
        }
    }

    private fun storeObject(pool: String, suffix: String, bytes: ByteArray): String {
        val digest = dataSha256(bytes)
        val destination = root.resolve("objects/$pool/$digest.$suffix")
        if (!Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) atomicWriteNew(destination, bytes)
        else require(dataSha256(Files.readAllBytes(destination)) == digest) { "content-addressed object is corrupt" }
        return digest
    }

    private fun refreshAll() {
        val artifactKeys = synchronized(this) { artifactFlows.keys.toList() }
        artifactKeys.forEach(::refreshArtifacts)
    }

    private fun refreshArtifacts(kind: String) {
        synchronized(refreshLock) {
            val values = catalog.artifactSnapshot().values.filter { !it.deleted && it.kind == kind }.map { stored ->
                ArtifactRecord(
                    stored.artifactRef(), stored.artifactOrigin(), stored.displayName, stored.mediaType,
                    Files.isRegularFile(artifactPath(stored), LinkOption.NOFOLLOW_LINKS) &&
                        runCatching { dataSha256(Files.readAllBytes(artifactPath(stored))) == stored.payloadDigest }.getOrDefault(false),
                )
            }
            synchronized(this) {
                artifactFlows.getOrPut(kind) { MutableStateFlow(emptyList()) }.value = values
            }
        }
    }

    private inner class ArtifactManagerImpl : ArtifactManager {
        override fun observe(kind: String): Flow<List<ArtifactRecord>> = operation {
            refreshArtifacts(kind)
            synchronized(this@PluginDataRuntime) { artifactFlows.getValue(kind) }
        }

        override suspend fun import(kind: String): ArtifactRef? = suspendOperation {
            val reader = io.openImport(PluginDataImportRequest(kind, null)) ?: return@suspendOperation null
            reader.use {
                val bytes = readAll(it)
                val stored = synchronized(publicationLock) {
                    val digest = storeObject("artifact", "blob", bytes)
                    val id = userRecordId(digest)
                    StoredArtifact(id, kind, digest, id, "application/octet-stream", "import").also {
                        catalog.createArtifact(it)
                    }
                }
                refreshArtifacts(kind)
                stored.artifactRef()
            }
        }

        override suspend fun ingest(
            kind: String,
            displayName: String,
            mediaType: String,
            payload: ReadablePayload,
        ): ArtifactIngestResult = suspendOperation {
            require(kind.isNotBlank() && displayName.isNotBlank() && mediaType.isNotBlank()) {
                "artifact ingest metadata must not be blank"
            }
            val stage = root.resolve("staging/${UUID.randomUUID()}.artifact")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                payload.open().use { input ->
                    Files.newOutputStream(stage, java.nio.file.StandardOpenOption.CREATE_NEW).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer, 0, buffer.size)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            size += count
                        }
                    }
                }
                require(size > 0L) { "artifact payload is empty" }
                val payloadDigest = digest.digest().joinToString("") { "%02x".format(it) }
                val stored = synchronized(publicationLock) {
                    val destination = root.resolve("objects/artifact/$payloadDigest.blob")
                    if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                        require(hashFile(destination) == payloadDigest) { "content-addressed artifact object is corrupt" }
                        Files.deleteIfExists(stage)
                    } else {
                        Files.move(stage, destination, StandardCopyOption.ATOMIC_MOVE)
                    }
                    StoredArtifact(
                        userRecordId(payloadDigest), kind, payloadDigest, displayName, mediaType, "created",
                    ).also(catalog::createArtifact)
                }
                refreshArtifacts(kind)
                ArtifactIngestResult.Committed(stored.artifactRef())
            } catch (error: Throwable) {
                Files.deleteIfExists(stage)
                if (error is CancellationException) throw error
                ArtifactIngestResult.Failed("ARTIFACT_INGEST_FAILED")
            }
        }

        override suspend fun open(ref: ArtifactRef): ArtifactReader = operation {
            val stored = requireArtifact(ref)
            acquirePayloadLease()
            try {
                FileArtifactReader(artifactPath(stored), ::releasePayloadLease)
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
        }

        override suspend fun export(ref: ArtifactRef): Boolean = suspendOperation {
            val stored = requireArtifact(ref)
            val writer = io.openExport(PluginDataExportRequest(stored.displayName, stored.mediaType, null))
                ?: return@suspendOperation false
            writer.use { output ->
                FileArtifactReader(artifactPath(stored), {}).use { input -> copy(input, output) }
                output.finish()
            }
            true
        }

        override suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot = operation {
            val stored = requireArtifact(ref)
            acquirePayloadLease()
            try {
                FileArtifactSnapshot(stored, artifactPath(stored), ::acquirePayloadLease, ::releasePayloadLease)
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
        }

        override suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult = operation {
            val stored = catalog.artifact(ref.id) ?: return@operation ArtifactDeleteResult.Missing(ref.id)
            if (stored.deleted) return@operation ArtifactDeleteResult.Missing(ref.id)
            if (stored.originKind == "package") return@operation ArtifactDeleteResult.Conflict("package artifacts cannot be deleted")
            catalog.deleteArtifact(stored.artifactId, stored.payloadDigest)
            refreshArtifacts(stored.kind)
            if (synchronized(this@PluginDataRuntime) { activePayloadLeases == 0 }) reclaimOrphans()
            ArtifactDeleteResult.Deleted
        }
    }

    private inner class ConfigurationStorageImpl : ConfigurationStorage {
        override suspend fun read(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot? = operation {
            val stored = catalog.configuration(ref.recordId.value) ?: return@operation null
            if (stored.deleted || stored.configurationRef<Any>() != ref) {
                return@operation null
            }
            FrozenConfigurationSnapshot(ref, readConfiguration(stored))
        }

        override suspend fun remove(ref: ConfigurationRef<*>): Boolean = suspendOperation {
            val current = catalog.configuration(ref.recordId.value) ?: return@suspendOperation false
            if (current.deleted || current.originKind == "package" || current.configurationRef<Any>() != ref) {
                return@suspendOperation false
            }
            val removed = synchronized(publicationLock) {
                catalog.deleteConfiguration(ref.recordId.value, ref.payloadDigest)
            }
            if (removed) {
                reclaimOrphans()
            }
            removed
        }

        override fun stage(
            typeId: ConfigurationTypeId,
            previous: ConfigurationRef<*>?,
        ): ConfigurationStorageStage {
            requireOpen("stage a configuration publication")
            previous?.let { ref ->
                require(ref.typeId == typeId) { "previous configuration ref has another type" }
                requireConfiguration(ref)
            }
            acquirePayloadLease()
            val path = root.resolve("staging/${UUID.randomUUID()}.configuration")
            try {
                Files.newOutputStream(path, java.nio.file.StandardOpenOption.CREATE_NEW).close()
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
            return StagedConfigurationPublication(typeId, previous, path)
        }

        private inner class StagedConfigurationPublication(
            private val typeId: ConfigurationTypeId,
            private val previous: ConfigurationRef<*>?,
            private val path: Path,
        ) : ConfigurationStorageStage {
            private var closed = false
            private var committed = false
            private val writer = Files.newOutputStream(path, java.nio.file.StandardOpenOption.WRITE)

            override val sink = ConfigurationBytesSink { bytes, offset, length -> synchronized(this) {
                check(!closed && !committed) { "configuration stage is closed" }
                require(offset >= 0 && length >= 0 && offset <= bytes.size - length)
                writer.write(bytes, offset, length)
            } }

            override suspend fun commit(publication: ConfigurationPublication): ConfigurationStorageResult {
                synchronized(this) {
                    check(!closed && !committed) { "configuration stage is closed" }
                    committed = true
                    writer.close()
                }
                return try {
                    suspendOperation {
                        require(publication.previous == previous) { "publication previous ref differs from its stage" }
                        if (previous == null) require(publication.origin !is ConfigurationOrigin.Package) {
                            "package configuration records are read only"
                        }
                        val bytes = Files.readAllBytes(path)
                        require(bytes.isNotEmpty()) { "configuration publication is empty" }
                        val digest = dataSha256(bytes)
                        val result = synchronized(publicationLock) {
                            val current = previous?.let { catalog.configuration(it.recordId.value) }
                            if (previous != null && (current == null || current.deleted || current.originKind == "package" ||
                                    current.configurationRef<Any>() != previous)) {
                                return@synchronized ConfigurationStorageResult.Conflict(current?.configurationRef<Any>())
                            }
                            val recordId = previous?.recordId?.value ?: userRecordId(digest)
                            val revision = (previous?.revision ?: 0L) + 1L
                            val now = System.currentTimeMillis()
                            val origin = publication.origin.toStoredOrigin()
                            if (current != null) require(origin.kind == current.originKind &&
                                origin.extension == current.originExtension && origin.resource == current.originResource &&
                                origin.recordId == current.originRecordId) { "configuration update cannot change origin" }
                            val stored = StoredConfiguration(
                                recordId = recordId,
                                ownerPluginId = typeId.ownerPluginId,
                                typeLocalId = typeId.localId,
                                payloadDigest = digest,
                                displayName = publication.displayName,
                                originKind = origin.kind,
                                originExtension = origin.extension,
                                originResource = origin.resource,
                                originRecordId = origin.recordId,
                                revision = revision,
                                targetScheme = publication.target?.scheme,
                                targetValue = publication.target?.value,
                                recordState = publication.state.name,
                                available = publication.available,
                                verification = publication.verification.name,
                                repositoryMetadata = publication.repositoryMetadata?.let(java.util.Base64.getEncoder()::encodeToString),
                                createdAtEpochMillis = current?.createdAtEpochMillis?.takeIf { it > 0 } ?: now,
                                updatedAtEpochMillis = now,
                                lastSuccessfulAtEpochMillis = current?.lastSuccessfulAtEpochMillis,
                            )
                            storeObject("configuration", "json", bytes)
                            if (current == null) catalog.createConfiguration(stored)
                            else catalog.updateConfiguration(stored, requireNotNull(previous).revision, previous.payloadDigest)
                            ConfigurationStorageResult.Published(stored.configurationRef<Any>())
                        }
                        result
                    }
                } catch (error: Throwable) {
                    ConfigurationStorageResult.Failed("CONFIGURATION_STORAGE_FAILED")
                } finally {
                    close()
                }
            }

            override fun close() {
                val release = synchronized(this) {
                    if (closed) false else {
                        closed = true
                        try { writer.close() } catch (_: Throwable) { }
                        true
                    }
                }
                if (release) {
                    Files.deleteIfExists(path)
                    releasePayloadLease()
                }
            }
        }
    }

    private fun requireConfiguration(ref: ConfigurationRef<*>): StoredConfiguration {
        val stored = requireNotNull(catalog.configuration(ref.recordId.value)) { "configuration record is missing" }
        require(!stored.deleted && stored.typeId() == ref.typeId && stored.revision == ref.revision && stored.payloadDigest == ref.payloadDigest) {
            "configuration reference does not match the catalog record"
        }
        readConfiguration(stored)
        return stored
    }

    private fun requireArtifact(ref: ArtifactRef): StoredArtifact {
        val stored = requireNotNull(catalog.artifact(ref.id)) { "artifact record is missing" }
        require(!stored.deleted && stored.kind == ref.kind && stored.payloadDigest == ref.digest) {
            "artifact reference does not match the catalog record"
        }
        val path = artifactPath(stored)
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && dataSha256(Files.readAllBytes(path)) == ref.digest) {
            "artifact payload is unavailable or corrupt"
        }
        return stored
    }

    private fun cleanStaging() {
        val staging = root.resolve("staging")
        if (!Files.isDirectory(staging)) return
        Files.list(staging).use { paths -> paths.forEach(::deleteTree) }
    }

    private fun reclaimOrphans() {
        if (synchronized(this) { activeOperations != 0 }) return
        synchronized(publicationLock) {
            val configurationDigests = catalog.configurationSnapshot().values.filterNot(StoredConfiguration::deleted)
                .filterNot { it.originKind == "package" }.mapTo(hashSetOf(), StoredConfiguration::payloadDigest)
            val artifactDigests = catalog.artifactSnapshot().values.filterNot(StoredArtifact::deleted)
                .filterNot { it.originKind == "package" }.mapTo(hashSetOf(), StoredArtifact::payloadDigest)
            reclaimPool(root.resolve("objects/configuration"), configurationDigests)
            if (synchronized(this) { activePayloadLeases == 0 }) {
                reclaimPool(root.resolve("objects/artifact"), artifactDigests)
            }
        }
    }

    private fun reclaimPool(directory: Path, retained: Set<String>) {
        if (!Files.isDirectory(directory)) return
        Files.list(directory).use { paths ->
            paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.forEach { path ->
                val digest = path.fileName.toString().substringBefore('.')
                if (digest !in retained) Files.deleteIfExists(path)
            }
        }
    }

    companion object {
        internal fun open(
            owner: PluginRuntimeSet,
            root: Path,
            extensions: PluginExtensionRuntime,
            modules: PluginModuleRuntime,
            services: PluginServiceRuntime,
            contexts: PluginRuntimeContextFactory,
            io: PluginDataIo,
        ): PluginDataRuntime = PluginDataRuntime(
            owner, root.toAbsolutePath().normalize(), extensions, modules, services, contexts, io,
        )
    }
}

internal suspend fun <T : ConfigurationDocument> ConfigurationRepository<T>.forkAsHost(
    ref: ConfigurationRef<T>,
): ConfigurationCommitResult<T> = fork(
    ref,
    HostConfigurationAttribution(ConfigurationOrigin.UserFork(ref.recordId)),
)

private fun hashFile(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private enum class DataRuntimeState { OPEN, CLOSING, CLOSED }

private data class AdmittedConfigurationRepository(
    val contribution: CoreRuntimeContribution,
    val repository: ConfigurationRepository<*>,
    val scope: ScopedServiceContainer,
)

private class FileArtifactReader(
    private val path: Path,
    private val onClose: () -> Unit,
) : ArtifactReader {
    private val input = Files.newInputStream(path)
    private var closed = false
    override val size: Long = Files.size(path)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(this) {
        check(!closed) { "artifact reader is closed" }
        input.read(buffer, offset, length)
    }
    override fun close() {
        val release = synchronized(this) { if (closed) false else { closed = true; true } }
        if (release) try { input.close() } finally { onClose() }
    }
}

private class FileArtifactSnapshot(
    record: StoredArtifact,
    private val path: Path,
    private val acquire: () -> Unit,
    private val release: () -> Unit,
) : ArtifactSnapshot {
    override val ref = record.artifactRef()
    override val mediaType = record.mediaType
    override val size = Files.size(path)
    override val digest = record.payloadDigest
    private var closed = false
    override val source = object : ReadablePayload {
        override fun open(): ArtifactReader = synchronized(this@FileArtifactSnapshot) {
            check(!closed) { "artifact snapshot is closed" }
            acquire()
            try { FileArtifactReader(path, release) } catch (error: Throwable) { release(); throw error }
        }
    }
    override fun close() {
        val doRelease = synchronized(this) { if (closed) false else { closed = true; true } }
        if (doRelease) release()
    }
}

private fun copy(input: ArtifactReader, output: ArtifactWriter) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer, 0, buffer.size)
        if (count < 0) return
        output.write(buffer, 0, count)
    }
}

private fun readAll(input: ArtifactReader): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer, 0, buffer.size)
        if (count < 0) return output.toByteArray()
        output.write(buffer, 0, count)
    }
}

private fun ConfigurationTypeIdModel.toApi() = ConfigurationTypeId(ownerPluginId, localId)
private fun LoadedPluginModule.dataRuntimeId() = RuntimeModuleId(plugin.identity.pluginId, module.id)
private fun packageRecordId(contribution: CoreRuntimeContribution, digest: String) =
    "pkg-${dataSha256("${contribution.owner.plugin.identity.semanticContentRoot}:${contribution.owner.module.id}:${contribution.model.id}:$digest".encodeToByteArray()).take(32)}"
private fun userRecordId(digest: String) = "usr-${digest.take(16)}-${UUID.randomUUID().toString().replace("-", "").take(12)}"
private fun StoredConfiguration.typeId() = ConfigurationTypeId(ownerPluginId, typeLocalId)
private fun <T : Any> StoredConfiguration.configurationRef() =
    ConfigurationRef<T>(ConfigurationRecordId(recordId), typeId(), payloadDigest, revision)
private fun StoredConfiguration.preferredKey() =
    "${ownerPluginId}/${typeLocalId}/${targetScheme.orEmpty()}/${targetValue.orEmpty()}"
private data class StoredOrigin(
    val kind: String,
    val extension: StoredExactRef? = null,
    val resource: StoredResourceRef? = null,
    val recordId: String? = null,
)
private fun ConfigurationOrigin.toStoredOrigin(): StoredOrigin = when (this) {
    is ConfigurationOrigin.Package -> StoredOrigin("package", resource = resource.stored())
    is ConfigurationOrigin.UserImport -> StoredOrigin("import", extension = importer?.stored())
    is ConfigurationOrigin.Provider -> StoredOrigin("provider", extension = source.stored())
    is ConfigurationOrigin.UserFork -> StoredOrigin("fork", recordId = source.value)
    is ConfigurationOrigin.UserCreated -> StoredOrigin("created", extension = owner?.stored())
}
private fun StoredArtifact.artifactRef() = ArtifactRef(artifactId, kind, payloadDigest)
private fun PluginResourceRef.stored() = StoredResourceRef(plugin.stored(), moduleId, resourceId)
private fun ExactExtensionRef.stored() = StoredExactRef(plugin.stored(), moduleId, extensionPointId, extensionId)
private fun PluginIdentity.stored() = StoredPluginIdentity(
    id, versionCode, target.platform.name, target.architecture.name, target.minimumPlatformVersion, semanticContentRoot,
)
private fun StoredPluginIdentity.toApi() = PluginIdentity(
    id, versionCode,
    PluginRuntimeTarget(PluginPlatform.valueOf(platform), PluginArchitecture.valueOf(architecture), minimumPlatformVersion),
    semanticContentRoot,
)
private fun StoredExactRef.toApi() = ExactExtensionRef(plugin.toApi(), moduleId, extensionPointId, extensionId)
private fun StoredResourceRef.toApi() = PluginResourceRef(plugin.toApi(), moduleId, resourceId)
private fun StoredConfiguration.configurationOrigin(): ConfigurationOrigin = when (originKind) {
    "package" -> ConfigurationOrigin.Package(requireNotNull(originResource).toApi())
    "import" -> ConfigurationOrigin.UserImport(originExtension?.toApi())
    "fork" -> ConfigurationOrigin.UserFork(ConfigurationRecordId(requireNotNull(originRecordId)))
    "provider" -> ConfigurationOrigin.Provider(requireNotNull(originExtension).toApi())
    "created" -> ConfigurationOrigin.UserCreated(originExtension?.toApi())
    "preparation" -> ConfigurationOrigin.Provider(requireNotNull(originExtension).toApi())
    else -> error("unknown configuration origin $originKind")
}
private fun StoredArtifact.artifactOrigin(): ArtifactOrigin = when (originKind) {
    "package" -> ArtifactOrigin.Package(requireNotNull(originResource).toApi())
    "import" -> ArtifactOrigin.UserImport(originExtension?.toApi())
    "created" -> ArtifactOrigin.UserCreated(originExtension?.toApi())
    else -> error("unknown artifact origin $originKind")
}
private const val CONFIGURATION_REPOSITORY_POINT = "ghostlock.configurationRepository"
private const val CONFIGURATION_SOURCE_POINT = "ghostlock.configurationSource"
private const val EXTRACTION_CATALOG_POINT = "ghostlock.extractionCatalog"
private const val CONFIGURATION_RESOURCE_POINT = "ghostlock.configurationResource"
private const val ARTIFACT_RESOURCE_POINT = "ghostlock.artifactResource"
private val H4_POINTS = listOf(
    CONFIGURATION_REPOSITORY_POINT,
    CONFIGURATION_SOURCE_POINT,
    EXTRACTION_CATALOG_POINT,
    CONFIGURATION_RESOURCE_POINT,
    ARTIFACT_RESOURCE_POINT,
)
