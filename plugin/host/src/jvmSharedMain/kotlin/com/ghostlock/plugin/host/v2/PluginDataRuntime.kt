package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.*
import com.ghostlock.plugin.core.v2.*
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.reflect.KClass
import kotlin.reflect.full.allSupertypes
import kotlin.reflect.full.createType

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
    private val preparationHooks: PreparationRuntimeHooks,
) : AutoCloseable {
    private val catalog: PluginDataCatalog
    private val types: MutableMap<ConfigurationTypeId, AdmittedConfigurationType>
    private val exchanges: MutableMap<ExactExtensionRef, AdmittedExchange>
    private val preparationTools: MutableMap<ExactExtensionRef, AdmittedPreparationTool>
    private val preparationRunner: PreparationRunner
    private val packageConfigurations = LinkedHashMap<String, Path>()
    private val packageArtifacts = LinkedHashMap<String, Path>()
    private val configurationFlows = HashMap<ConfigurationTypeId, MutableStateFlow<List<ConfigurationRecord<Any>>>>()
    private val artifactFlows = HashMap<String, MutableStateFlow<List<ArtifactRecord>>>()
    private val dataFailures = ArrayList<PluginFailure>()
    private var state = DataRuntimeState.OPEN
    private var activeOperations = 0
    private var activePayloadLeases = 0
    private var runtimeMapsReady = false
    private var runCoordinator: PluginRunCoordinator? = null
    private val publicationLock = Any()
    private val refreshLock = Any()

    val configurations: ConfigurationManager
    val artifacts: ArtifactManager
    val preparations: PreparationManager

    init {
        createNoFollowDirectories(root, Path.of("objects", "configuration"))
        createNoFollowDirectories(root, Path.of("objects", "artifact"))
        createNoFollowDirectories(root, Path.of("staging"))
        cleanStaging()
        isolatePreexistingH4Failures()
        val admittedTypes = admitTypes()
        val initiallyActiveTypes = extensions.coreContributions(CONFIGURATION_TYPE_POINT).toSet()
        val filteredTypes = admittedTypes.filterValues { it.contribution in initiallyActiveTypes }
        val admittedExchanges = admitExchanges(filteredTypes)
        val admittedPreparationTools = admitPreparationTools()
        val activeTypes = extensions.coreContributions(CONFIGURATION_TYPE_POINT).toSet()
        val activeExchangeRefs = listOf(CONFIGURATION_IMPORTER_POINT, CONFIGURATION_EXPORTER_POINT)
            .flatMap(extensions::coreContributions).mapTo(hashSetOf(), CoreRuntimeContribution::exactRef)
        val activePreparationRefs = extensions.coreContributions(PREPARATION_TOOL_POINT)
            .mapTo(hashSetOf(), CoreRuntimeContribution::exactRef)
        types = LinkedHashMap(filteredTypes.filterValues { it.contribution in activeTypes })
        exchanges = LinkedHashMap(admittedExchanges.filterKeys { it in activeExchangeRefs })
        preparationTools = LinkedHashMap(admittedPreparationTools.filterKeys { it in activePreparationRefs })
        runtimeMapsReady = true
        catalog = PluginDataCatalog(root, ::validateStoredConfiguration, ::validateStoredArtifact)
        projectPackageResources()
        reclaimOrphans()
        configurations = ConfigurationManagerImpl(null)
        artifacts = ArtifactManagerImpl()
        preparationRunner = PreparationRunner(
            root = root,
            tools = preparationTools.values.toList(),
            services = services,
            contexts = contexts,
            freezeConfiguration = ::freezePreparationConfiguration,
            freezeArtifact = ::freezePreparationArtifact,
            requireType = ::preparationType,
            publish = ::publishPreparation,
            recordFailure = ::recordPreparationFailure,
            acquireSessionLease = ::acquirePayloadLease,
            releaseSessionLease = ::releasePayloadLease,
            hooks = preparationHooks,
            invokeChild = ::invokePreparationChild,
        )
        preparations = preparationRunner
    }

    fun configurations(caller: ExactExtensionRef?): ConfigurationManager {
        synchronized(this) { requireOpen("obtain a configuration manager") }
        caller?.let(extensions::requireCoreContribution)
        return ConfigurationManagerImpl(caller)
    }

    fun failures(): List<PluginFailure> = synchronized(this) { extensions.failures() + dataFailures.toList() }

    internal fun acquireUiLease() = acquirePayloadLease()

    internal fun releaseUiLease() = releasePayloadLease()

    internal suspend fun freezeRunConfiguration(ref: ConfigurationRef<*>): FrozenRunConfigurationSource {
        val admitted = synchronized(this) {
            requireOpen("freeze a run configuration")
            requireNotNull(types[ref.typeId]) { "configuration type is not admitted: ${ref.typeId}" }
        }
        val snapshot = configurations.snapshot(ref)
        return FrozenRunConfigurationSource(
            snapshot = snapshot,
            valueType = PluginTypeId(
                admitted.contribution.owner.plugin.identity.pluginId,
                admitted.contribution.owner.module.id,
                admitted.type.valueClass.java.name,
            ),
        )
    }

    internal suspend fun freezeRunArtifact(ref: ArtifactRef): ArtifactSnapshot = artifacts.snapshot(ref)

    internal fun bindRunCoordinator(coordinator: PluginRunCoordinator) = synchronized(this) {
        requireOpen("bind a run coordinator")
        val current = runCoordinator
        require(current == null || current === coordinator) { "data runtime already has a different run coordinator" }
        runCoordinator = coordinator
    }

    private fun invokePreparationChild(
        tool: ExactExtensionRef,
        executionDomain: ExecutionDomain,
        call: OperationCall,
        configurations: List<FrozenPreparationConfiguration>,
        artifacts: List<ArtifactSnapshot>,
    ): PluginRunSession = synchronized(this) {
        requireOpen("invoke a preparation child operation")
        requireNotNull(runCoordinator) { "preparation child operation runtime is unavailable" }
    }.startPreparationChild(tool, executionDomain, call, configurations, artifacts)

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
            preparationRunner.closeRunner()
        } catch (error: Throwable) {
            synchronized(this) { state = DataRuntimeState.OPEN }
            throw error
        }
        owner.dataRuntimeClosed(this)
        synchronized(this) { state = DataRuntimeState.CLOSED }
    }

    private fun admitTypes(): Map<ConfigurationTypeId, AdmittedConfigurationType> {
        val admitted = linkedMapOf<ConfigurationTypeId, AdmittedConfigurationType>()
        extensions.coreContributions(CONFIGURATION_TYPE_POINT).forEach { contribution ->
            try {
                val moduleId = contribution.owner.dataRuntimeId()
                val implementationName = requireNotNull(contribution.model.implementationClass)
                val implementation = modules.requireOwnedClass(moduleId, implementationName)
                require(ConfigurationType::class.java.isAssignableFrom(implementation)) {
                    "$implementationName does not implement ConfigurationType"
                }
                val constructors = implementation.constructors.filter { constructor ->
                    Modifier.isPublic(constructor.modifiers) &&
                        constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
                }
                require(constructors.size == 1 && implementation.constructors.size == 1) {
                    "$implementationName must have exactly one public (PluginContext) constructor"
                }
                @Suppress("UNCHECKED_CAST")
                val type = constructors.single().newInstance(contexts.context(moduleId, null)) as ConfigurationType<Any>
                require(type.id == ConfigurationTypeId(moduleId.pluginId, contribution.model.id)) {
                    "configuration type id differs from its exact manifest contribution"
                }
                val visibleLoaders = buildList {
                    add(modules.loader(moduleId.pluginId, moduleId.moduleId))
                    contribution.owner.module.dependencies.forEach { dependency ->
                        val dependencyModule = dependency.moduleId ?: owner.pluginSet.plugins.single {
                            it.installed.identity.pluginId == dependency.pluginId
                        }.installed.admitted.manifest.main.id
                        add(modules.loader(dependency.pluginId, dependencyModule))
                    }
                }
                require(requireNotNull(type.valueClass.java.classLoader) in visibleLoaders) {
                    "configuration value class is not owned by the declaring module or a visible dependency"
                }
                @Suppress("UNCHECKED_CAST")
                val serializer = serializer(type.valueClass.createType()) as KSerializer<Any>
                require(admitted.put(type.id, AdmittedConfigurationType(contribution, type, serializer)) == null) {
                    "duplicate configuration type ${type.id}"
                }
            } catch (error: Throwable) {
                isolateOptional(contribution, error)
            }
        }
        return admitted
    }

    private fun isolatePreexistingH4Failures() {
        extensions.failures().filter { failure ->
            failure.subject.substringBefore('/') in H4_POINTS
        }.groupBy { failure -> RuntimeModuleId(failure.plugin.id, failure.module.id) }
            .forEach { (moduleId, failures) ->
                H4_POINTS.flatMap(extensions::coreContributions)
                    .filter { it.owner.dataRuntimeId() == moduleId }
                    .forEach(extensions::removeCoreContribution)
                dataFailures += contexts.failure(
                    moduleId,
                    "h4-fragment",
                    PluginFailurePhase.VALIDATE,
                    failures.first(),
                )
            }
    }

    private fun admitExchanges(
        admittedTypes: Map<ConfigurationTypeId, AdmittedConfigurationType>,
    ): Map<ExactExtensionRef, AdmittedExchange> {
        val admitted = linkedMapOf<ExactExtensionRef, AdmittedExchange>()
        listOf(CONFIGURATION_IMPORTER_POINT, CONFIGURATION_EXPORTER_POINT).forEach { point ->
            extensions.coreContributions(point).forEach { contribution ->
                try {
                    val properties = contribution.properties as ConfigurationExchangeBeanModel
                    val typeId = properties.configurationTypeId.toApi()
                    val type = requireNotNull(admittedTypes[typeId]) { "configuration exchange type is not admitted" }
                    val moduleId = contribution.owner.dataRuntimeId()
                    val implementationName = requireNotNull(contribution.model.implementationClass)
                    val implementation = modules.requireOwnedClass(moduleId, implementationName)
                    val contract = if (point == CONFIGURATION_IMPORTER_POINT) {
                        ConfigurationImporter::class
                    } else {
                        ConfigurationExporter::class
                    }
                    require(contract.java.isAssignableFrom(implementation)) {
                        "$implementationName does not implement ${contract.simpleName}"
                    }
                    val generic = implementation.kotlin.allSupertypes.singleOrNull { it.classifier == contract }
                        ?: error("configuration exchange has no unique generic contract")
                    require(generic.arguments.single().type?.classifier == type.type.valueClass) {
                        "configuration exchange generic type differs from its configuration type"
                    }
                    val constructors = implementation.constructors.filter { constructor ->
                        Modifier.isPublic(constructor.modifiers) &&
                            constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
                    }
                    require(constructors.size == 1 && implementation.constructors.size == 1) {
                        "$implementationName must have exactly one public (PluginContext) constructor"
                    }
                    val ref = contribution.exactRef()
                    admitted[ref] = AdmittedExchange(
                        contribution,
                        type,
                        if (point == CONFIGURATION_IMPORTER_POINT) ConfigurationExchangeDirection.IMPORT
                        else ConfigurationExchangeDirection.EXPORT,
                        constructors.single(),
                    )
                } catch (error: Throwable) {
                    isolateOptional(contribution, error)
                }
            }
        }
        return admitted
    }

    private fun admitPreparationTools(): Map<ExactExtensionRef, AdmittedPreparationTool> {
        val admitted = linkedMapOf<ExactExtensionRef, AdmittedPreparationTool>()
        extensions.coreContributions(PREPARATION_TOOL_POINT).forEach { contribution ->
            try {
                val properties = contribution.properties as PreparationToolBeanModel
                val moduleId = contribution.owner.dataRuntimeId()
                val entryClass = modules.requireOwnedClass(moduleId, properties.entryClass)
                require(PreparationTool::class.java.isAssignableFrom(entryClass)) {
                    "${properties.entryClass} does not implement PreparationTool"
                }
                val constructors = entryClass.constructors.filter { constructor ->
                    Modifier.isPublic(constructor.modifiers) &&
                        constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
                }
                require(constructors.size == 1 && entryClass.constructors.size == 1) {
                    "${properties.entryClass} must have exactly one public (PluginContext) constructor"
                }
                val requestClass = modules.requireOwnedClass(moduleId, properties.requestClass)
                require(PreparationRequest::class.java.isAssignableFrom(requestClass)) {
                    "${properties.requestClass} does not implement PreparationRequest"
                }
                @Suppress("UNCHECKED_CAST")
                val requestSerializer = serializer(requestClass.kotlin.createType()) as KSerializer<Any>
                val reportClass = properties.reportClass?.let { modules.requireOwnedClass(moduleId, it) }
                @Suppress("UNCHECKED_CAST")
                val reportSerializer = reportClass?.let {
                    serializer(it.kotlin.createType()) as KSerializer<Any>
                }
                val exactRef = contribution.exactRef()
                require(
                    admitted.put(
                        exactRef,
                        AdmittedPreparationTool(
                            contribution = contribution,
                            requestClass = requestClass,
                            requestSerializer = requestSerializer,
                            reportClass = reportClass,
                            reportSerializer = reportSerializer,
                            constructor = constructors.single(),
                        ),
                    ) == null,
                ) { "duplicate preparation tool $exactRef" }
            } catch (error: Throwable) {
                isolateOptional(contribution, error)
            }
        }
        return admitted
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
            val admitted = requireNotNull(types[typeId]) { "configuration resource type is not admitted" }
            val resource = contribution.owner.module.resources.single { it.id == properties.resourceId }
            val path = packageResourcePath(contribution, resource)
            val bytes = Files.readAllBytes(path)
            val value = JSON.decodeFromString(admitted.serializer, bytes.decodeToString())
            require(admitted.type.validate(value).isEmpty()) { "package configuration does not pass validation" }
            val digest = dataSha256(bytes)
            val ref = ConfigurationRef<Any>(ConfigurationRecordId(packageRecordId(contribution, digest)), typeId, digest)
            val resourceRef = PluginResourceRef(
                contribution.owner.plugin.toApiIdentity(), contribution.owner.module.id, resource.id,
            )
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
            val resourceRef = PluginResourceRef(
                contribution.owner.plugin.toApiIdentity(), contribution.owner.module.id, resource.id,
            )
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
        val path = if (record.originKind == "package") return else {
            root.resolve("objects/configuration/${record.payloadDigest}.json")
        }
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "configuration object is missing" }
        val bytes = Files.readAllBytes(path)
        require(dataSha256(bytes) == record.payloadDigest) { "configuration object digest differs" }
    }

    private fun validateStoredArtifact(record: StoredArtifact) {
        val path = if (record.originKind == "package") return else {
            root.resolve("objects/artifact/${record.payloadDigest}.blob")
        }
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "artifact object is missing" }
        require(dataSha256(Files.readAllBytes(path)) == record.payloadDigest) { "artifact object digest differs" }
    }

    private fun isolateOptional(contribution: CoreRuntimeContribution, error: Throwable): Nothing? {
        if (contribution.owner.module.loading != ModuleLoadingModel.OPTIONAL) throw error
        val moduleId = contribution.owner.dataRuntimeId()
        H4_POINTS.flatMap(extensions::coreContributions)
            .filter { it.owner.dataRuntimeId() == moduleId }
            .forEach(extensions::removeCoreContribution)
        if (runtimeMapsReady) {
            types.entries.removeIf { it.value.contribution.owner.dataRuntimeId() == moduleId }
            exchanges.entries.removeIf { it.value.contribution.owner.dataRuntimeId() == moduleId }
            preparationTools.entries.removeIf { it.value.contribution.owner.dataRuntimeId() == moduleId }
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
            val reclaim = synchronized(this) {
                activeOperations--
                activeOperations == 0 && activePayloadLeases == 0
            }
            if (reclaim) reclaimOrphans()
        }
    }

    private suspend inline fun <T> suspendOperation(crossinline block: suspend () -> T): T {
        synchronized(this) {
            requireOpen("use data runtime")
            activeOperations++
        }
        try {
            return block()
        } finally {
            val reclaim = synchronized(this) {
                activeOperations--
                activeOperations == 0 && activePayloadLeases == 0
            }
            if (reclaim) reclaimOrphans()
        }
    }

    private fun acquirePayloadLease() = synchronized(this) {
        requireOpen("open a data lease")
        activePayloadLeases++
    }

    private fun releasePayloadLease() {
        val reclaim = synchronized(this) {
            check(activePayloadLeases > 0) { "data lease underflow" }
            activePayloadLeases--
            activePayloadLeases == 0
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
        return Files.readAllBytes(path).also { require(dataSha256(it) == record.payloadDigest) { "configuration digest differs" } }
    }

    private fun storeObject(pool: String, suffix: String, bytes: ByteArray): String {
        val digest = dataSha256(bytes)
        val destination = root.resolve("objects/$pool/$digest.$suffix")
        if (!Files.exists(destination)) atomicWriteNew(destination, bytes)
        else require(dataSha256(Files.readAllBytes(destination)) == digest) { "content-addressed object is corrupt" }
        return digest
    }

    private fun refreshAll() {
        val configurationKeys = synchronized(this) { configurationFlows.keys.toList() }
        val artifactKeys = synchronized(this) { artifactFlows.keys.toList() }
        configurationKeys.forEach(::refreshConfigurations)
        artifactKeys.forEach(::refreshArtifacts)
    }

    @Suppress("UNCHECKED_CAST")
    private fun refreshConfigurations(typeId: ConfigurationTypeId) {
        synchronized(refreshLock) {
            val values = catalog.configurationSnapshot().values.filter { !it.deleted && it.typeId() == typeId }.map { stored ->
                ConfigurationRecord(
                    stored.configurationRef(), stored.configurationOrigin(), stored.displayName,
                    runCatching { readConfiguration(stored) }.isSuccess,
                )
            }
            synchronized(this) {
                configurationFlows.getOrPut(typeId) { MutableStateFlow(emptyList()) }.value = values
            }
        }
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

    private inner class ConfigurationManagerImpl(private val caller: ExactExtensionRef?) : ConfigurationManager {
        override fun <T : Any> observe(type: ConfigurationType<T>): Flow<List<ConfigurationRecord<T>>> = operation {
            val admitted = requireType(type)
            refreshConfigurations(admitted.type.id)
            @Suppress("UNCHECKED_CAST")
            synchronized(this@PluginDataRuntime) {
                configurationFlows.getValue(admitted.type.id) as Flow<List<ConfigurationRecord<T>>>
            }
        }

        override fun exchanges(typeId: ConfigurationTypeId): List<ConfigurationExchangeEntry> = operation {
            exchanges.mapNotNull { (ref, value) ->
                if (value.type.type.id == typeId) ConfigurationExchangeEntry(ref, typeId, value.direction) else null
            }
        }

        override suspend fun <T : Any> import(
            type: ConfigurationType<T>, importer: ExactExtensionRef,
        ): ConfigurationImportOutcome<T> = suspendOperation {
            val admittedType = requireType(type)
            val admitted = requireNotNull(exchanges[importer]) { "configuration importer is not admitted" }
            require(admitted.direction == ConfigurationExchangeDirection.IMPORT && admitted.type === admittedType)
            val reader = io.openImport(PluginDataImportRequest("configuration", importer))
                ?: return@suspendOperation ConfigurationImportOutcome.Cancelled
            reader.use {
                @Suppress("UNCHECKED_CAST")
                val instance = admitted.constructor.newInstance(contexts.context(admitted.contribution.owner.dataRuntimeId(), null))
                    as ConfigurationImporter<T>
                when (val result = instance.import(it)) {
                    is ImportResult.Success -> ConfigurationImportOutcome.Imported(
                        saveValue(admittedType, result.value, result.displayName, "import", importer),
                    )
                    is ImportResult.Unsupported -> ConfigurationImportOutcome.Unsupported(result.reason)
                    is ImportResult.Failed -> ConfigurationImportOutcome.Failed(result.code, result.message)
                    ImportResult.Cancelled -> ConfigurationImportOutcome.Cancelled
                }
            }
        }

        override suspend fun export(ref: ConfigurationRef<*>, exporter: ExactExtensionRef): ExportResult = suspendOperation {
            val admitted = requireNotNull(exchanges[exporter]) { "configuration exporter is not admitted" }
            require(admitted.direction == ConfigurationExchangeDirection.EXPORT && admitted.type.type.id == ref.typeId)
            val stored = requireConfiguration(ref)
            val output = io.openExport(PluginDataExportRequest(stored.displayName, CONFIGURATION_MEDIA_TYPE, exporter))
                ?: return@suspendOperation ExportResult.Cancelled
            output.use {
                val value = JSON.decodeFromString(admitted.type.serializer, readConfiguration(stored).decodeToString())
                @Suppress("UNCHECKED_CAST")
                val instance = admitted.constructor.newInstance(contexts.context(admitted.contribution.owner.dataRuntimeId(), null))
                    as ConfigurationExporter<Any>
                when (val result = instance.export(value, it)) {
                    is ExportResult.Success -> {
                        val actual = it.finish()
                        require(actual == result.bytesWritten) { "exporter byte count differs from the Host writer" }
                        ExportResult.Success(actual)
                    }
                    is ExportResult.Failed -> result
                    ExportResult.Cancelled -> result
                }
            }
        }

        override suspend fun <T : Any> load(ref: ConfigurationRef<T>): T = operation {
            val stored = requireConfiguration(ref)
            val admitted = requireNotNull(types[ref.typeId])
            @Suppress("UNCHECKED_CAST")
            JSON.decodeFromString(admitted.serializer, readConfiguration(stored).decodeToString()) as T
        }

        override suspend fun <T : Any> save(
            type: ConfigurationType<T>, value: T, displayName: String,
        ): ConfigurationRef<T> = operation { saveValue(requireType(type), value, displayName, "created", caller) }

        override suspend fun <T : Any> fork(ref: ConfigurationRef<T>): ConfigurationRef<T> = operation {
            val stored = requireConfiguration(ref)
            val admitted = requireNotNull(types[ref.typeId])
            val bytes = readConfiguration(stored)
            createConfiguration(admitted, bytes, stored.displayName, "fork", originRecordId = ref.recordId.value)
        }

        override suspend fun delete(ref: ConfigurationRef<*>): DeleteResult = operation {
            val stored = catalog.configuration(ref.recordId.value) ?: return@operation DeleteResult.Missing(ref.recordId)
            if (stored.deleted) return@operation DeleteResult.Missing(ref.recordId)
            if (stored.originKind == "package") return@operation DeleteResult.Conflict("package configurations cannot be deleted")
            if (!catalog.deleteConfiguration(stored.recordId, stored.payloadDigest)) {
                return@operation DeleteResult.Conflict("configuration is selected")
            }
            refreshConfigurations(ref.typeId)
            reclaimOrphans()
            DeleteResult.Deleted
        }

        override suspend fun selection(key: ConfigurationSelectionKey): ConfigurationSelection = operation {
            catalog.selection(key.storedKey())?.let { selectionToApi(it, key) } ?: ConfigurationSelection(key, null, 0)
        }

        override suspend fun select(
            key: ConfigurationSelectionKey, expectedRevision: Long, ref: ConfigurationRef<*>?,
        ): SelectResult = operation {
            val current = catalog.selection(key.storedKey())?.let { selectionToApi(it, key) }
                ?: ConfigurationSelection(key, null, 0)
            if (current.revision != expectedRevision) return@operation SelectResult.RevisionConflict(current)
            if (ref != null && runCatching { requireConfiguration(ref) }.isFailure) return@operation SelectResult.Unavailable(ref)
            val next = StoredSelection(key.storedKey(), ref?.recordId?.value, expectedRevision + 1)
            when (val result = catalog.select(next, expectedRevision, current.ref?.recordId?.value)) {
                is CatalogSelectResult.Applied -> SelectResult.Selected(selectionToApi(result.selection, key))
                is CatalogSelectResult.RevisionConflict ->
                    SelectResult.RevisionConflict(selectionToApi(result.current, key))
                CatalogSelectResult.Unavailable -> SelectResult.Unavailable(requireNotNull(ref))
            }
        }

        override suspend fun snapshot(ref: ConfigurationRef<*>): ConfigurationSnapshot = operation {
            val stored = requireConfiguration(ref)
            ConfigurationSnapshot(ref, CONFIGURATION_MEDIA_TYPE, readConfiguration(stored))
        }

        private fun <T : Any> saveValue(
            admitted: AdmittedConfigurationType, value: T, displayName: String,
            originKind: String, origin: ExactExtensionRef?,
        ): ConfigurationRef<T> {
            require(admitted.type.valueClass.isInstance(value)) { "configuration value has the wrong exact class" }
            @Suppress("UNCHECKED_CAST")
            val anyValue = value as Any
            require(admitted.type.validate(anyValue).isEmpty()) { "configuration value does not pass validation" }
            val bytes = JSON.encodeToString(admitted.serializer, anyValue).encodeToByteArray()
            return createConfiguration(admitted, bytes, displayName, originKind, originExtension = origin)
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

    private fun requireType(type: ConfigurationType<*>): AdmittedConfigurationType {
        val admitted = requireNotNull(types[type.id]) { "configuration type is not admitted" }
        require(admitted.type.javaClass === type.javaClass && admitted.type.valueClass === type.valueClass) {
            "configuration type class identity differs"
        }
        return admitted
    }

    private fun preparationType(type: ConfigurationType<*>): PreparationConfigurationType {
        val admitted = requireType(type)
        return PreparationConfigurationType(admitted.type, admitted.serializer)
    }

    private fun freezePreparationConfiguration(ref: ConfigurationRef<*>): FrozenPreparationConfiguration {
        val stored = requireConfiguration(ref)
        val admitted = requireNotNull(types[ref.typeId]) { "configuration type is not admitted" }
        return FrozenPreparationConfiguration(
            ref,
            readConfiguration(stored),
            PreparationConfigurationType(admitted.type, admitted.serializer),
        )
    }

    private fun freezePreparationArtifact(ref: ArtifactRef): ArtifactSnapshot {
        val stored = requireArtifact(ref)
        acquirePayloadLease()
        return try {
            FileArtifactSnapshot(stored, artifactPath(stored), ::acquirePayloadLease, ::releasePayloadLease)
        } catch (error: Throwable) {
            releasePayloadLease()
            throw error
        }
    }

    private fun publishPreparation(
        tool: ExactExtensionRef,
        configurations: List<PreparedConfigurationOutput>,
        artifacts: List<PreparedArtifactOutput>,
        report: Any?,
        beforeCommit: () -> Unit,
        publishIfCurrent: (() -> Unit) -> Boolean,
    ): PreparationTerminal.Succeeded {
        val storedConfigurations = ArrayList<StoredConfiguration>(configurations.size)
        val storedArtifacts = ArrayList<StoredArtifact>(artifacts.size)
        val selections = ArrayList<StoredPreparationSelection>()
        try {
            synchronized(publicationLock) {
                configurations.forEach { output ->
                    val admitted = requireNotNull(types[output.prepared.typeId]) {
                        "prepared configuration type is not admitted"
                    }
                    require(
                        output.type.type.id == admitted.type.id &&
                            output.type.type.valueClass === admitted.type.valueClass &&
                            output.type.serializer === admitted.serializer,
                    ) { "prepared configuration type identity differs" }
                    val value = JSON.decodeFromString(admitted.serializer, output.prepared.jsonBytes.decodeToString())
                    require(admitted.type.validate(value).isEmpty()) {
                        "prepared configuration does not pass validation"
                    }
                    val canonical = JSON.encodeToString(admitted.serializer, value).encodeToByteArray()
                    require(dataSha256(canonical) == output.prepared.payloadDigest) {
                        "prepared configuration digest differs"
                    }
                    val digest = storeObject("configuration", "json", canonical)
                    val stored = StoredConfiguration(
                        recordId = userRecordId(digest),
                        ownerPluginId = admitted.type.id.ownerPluginId,
                        typeLocalId = admitted.type.id.localId,
                        payloadDigest = digest,
                        displayName = "preparation.${admitted.type.id.localId}",
                        originKind = "preparation",
                        originExtension = tool.stored(),
                    )
                    storedConfigurations += stored
                    output.prepared.selectKey?.let { key ->
                        val expectedRevision = requireNotNull(output.prepared.expectedSelectionRevision)
                        val current = catalog.selection(key.storedKey())
                        require((current?.revision ?: 0L) == expectedRevision) {
                            "prepared selection revision differs"
                        }
                        selections += StoredPreparationSelection(
                            value = StoredSelection(key.storedKey(), stored.recordId, expectedRevision + 1),
                            expectedRevision = expectedRevision,
                            expectedRecordId = current?.recordId,
                        )
                    }
                }
                require(selections.map { it.value.key }.toSet().size == selections.size) {
                    "preparation updates a selection key more than once"
                }
                artifacts.forEach { output ->
                    val bytes = Files.readAllBytes(output.path)
                    require(dataSha256(bytes) == output.prepared.expectedDigest) {
                        "prepared artifact digest differs"
                    }
                    val digest = storeObject("artifact", "blob", bytes)
                    storedArtifacts += StoredArtifact(
                        artifactId = userRecordId(digest),
                        kind = output.prepared.kind,
                        payloadDigest = digest,
                        displayName = "preparation.${output.prepared.kind}",
                        mediaType = output.prepared.mediaType,
                        originKind = "preparation",
                        originExtension = tool.stored(),
                    )
                }
                preparationHooks.afterObjectsFinalizedBeforeCommit()
                require(publishIfCurrent {
                    beforeCommit()
                    catalog.publishPreparation(storedConfigurations, storedArtifacts, selections)
                    runCatching { preparationHooks.afterCommitPublishedBeforeReturn() }
                        .exceptionOrNull()
                        ?.let { error ->
                            runCatching {
                                recordPreparationFailure(requireNotNull(preparationTools[tool]), error)
                            }
                        }
                }) { "preparation result is no longer current" }
            }
        } catch (error: Throwable) {
            reclaimOrphans()
            throw error
        }
        runCatching {
            configurations.mapTo(linkedSetOf()) { it.prepared.typeId }.forEach(::refreshConfigurations)
            artifacts.mapTo(linkedSetOf()) { it.prepared.kind }.forEach(::refreshArtifacts)
        }.onFailure { error ->
            runCatching {
                val contribution = requireNotNull(preparationTools[tool]).contribution
                val failure = contexts.failure(
                    contribution.owner.dataRuntimeId(),
                    "preparation-refresh",
                    PluginFailurePhase.VALIDATE,
                    error,
                )
                synchronized(this) { dataFailures += failure }
            }
        }
        return PreparationTerminal.Succeeded(
            storedConfigurations.map { it.configurationRef<Any>() },
            storedArtifacts.map(StoredArtifact::artifactRef),
            report,
        )
    }

    private fun recordPreparationFailure(tool: AdmittedPreparationTool, error: Throwable) {
        val failure = contexts.failure(
            tool.contribution.owner.dataRuntimeId(),
            "preparation:${tool.exactRef.extensionId}",
            PluginFailurePhase.VALIDATE,
            error,
        )
        synchronized(this) { dataFailures += failure }
    }

    private fun requireConfiguration(ref: ConfigurationRef<*>): StoredConfiguration {
        val stored = requireNotNull(catalog.configuration(ref.recordId.value)) { "configuration record is missing" }
        require(!stored.deleted && stored.typeId() == ref.typeId && stored.payloadDigest == ref.payloadDigest) {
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

    private fun selectionToApi(value: StoredSelection, key: ConfigurationSelectionKey): ConfigurationSelection {
        val ref = value.recordId?.let { recordId ->
            val record = requireNotNull(catalog.configuration(recordId)) { "selected configuration record is missing" }
            record.configurationRef<Any>()
        }
        return ConfigurationSelection(key, ref, value.revision)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> createConfiguration(
        admitted: AdmittedConfigurationType,
        bytes: ByteArray,
        displayName: String,
        originKind: String,
        originExtension: ExactExtensionRef? = null,
        originRecordId: String? = null,
    ): ConfigurationRef<T> {
        val value = JSON.decodeFromString(admitted.serializer, bytes.decodeToString())
        require(admitted.type.validate(value).isEmpty()) { "configuration value does not pass validation" }
        val canonical = JSON.encodeToString(admitted.serializer, value).encodeToByteArray()
        val stored = synchronized(publicationLock) {
            val digest = storeObject("configuration", "json", canonical)
            val recordId = userRecordId(digest)
            StoredConfiguration(
                recordId, admitted.type.id.ownerPluginId, admitted.type.id.localId, digest, displayName,
                originKind, originExtension = originExtension?.stored(), originRecordId = originRecordId,
            ).also(catalog::createConfiguration)
        }
        refreshConfigurations(admitted.type.id)
        return stored.configurationRef<Any>() as ConfigurationRef<T>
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
            preparationHooks: PreparationRuntimeHooks = PreparationRuntimeHooks.None,
        ): PluginDataRuntime = PluginDataRuntime(
            owner, root.toAbsolutePath().normalize(), extensions, modules, services, contexts, io, preparationHooks,
        )
    }
}

private enum class DataRuntimeState { OPEN, CLOSING, CLOSED }

private data class AdmittedConfigurationType(
    val contribution: CoreRuntimeContribution,
    val type: ConfigurationType<Any>,
    val serializer: KSerializer<Any>,
)

private data class AdmittedExchange(
    val contribution: CoreRuntimeContribution,
    val type: AdmittedConfigurationType,
    val direction: ConfigurationExchangeDirection,
    val constructor: java.lang.reflect.Constructor<*>,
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
private fun <T : Any> StoredConfiguration.configurationRef() = ConfigurationRef<T>(ConfigurationRecordId(recordId), typeId(), payloadDigest)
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
    "created" -> ConfigurationOrigin.UserCreated(originExtension?.toApi())
    "preparation" -> ConfigurationOrigin.Preparation(requireNotNull(originExtension).toApi())
    else -> error("unknown configuration origin $originKind")
}
private fun StoredArtifact.artifactOrigin(): ArtifactOrigin = when (originKind) {
    "package" -> ArtifactOrigin.Package(requireNotNull(originResource).toApi())
    "import" -> ArtifactOrigin.UserImport(originExtension?.toApi())
    "created" -> ArtifactOrigin.UserCreated(originExtension?.toApi())
    "preparation" -> ArtifactOrigin.Preparation(requireNotNull(originExtension).toApi())
    else -> error("unknown artifact origin $originKind")
}
private fun ConfigurationSelectionKey.storedKey() =
    "${backend.pluginId}/${backend.moduleId}/${backend.extensionPointId}/${backend.extensionId}/$slotId"
private val JSON = Json { ignoreUnknownKeys = false }
private const val CONFIGURATION_MEDIA_TYPE = "application/json"
private const val CONFIGURATION_TYPE_POINT = "ghostlock.configurationType"
private const val CONFIGURATION_IMPORTER_POINT = "ghostlock.configurationImporter"
private const val CONFIGURATION_EXPORTER_POINT = "ghostlock.configurationExporter"
private const val CONFIGURATION_RESOURCE_POINT = "ghostlock.configurationResource"
private const val ARTIFACT_RESOURCE_POINT = "ghostlock.artifactResource"
private const val PREPARATION_TOOL_POINT = "ghostlock.preparationTool"
private val H4_POINTS = listOf(
    CONFIGURATION_TYPE_POINT,
    CONFIGURATION_IMPORTER_POINT,
    CONFIGURATION_EXPORTER_POINT,
    CONFIGURATION_RESOURCE_POINT,
    ARTIFACT_RESOURCE_POINT,
    PREPARATION_TOOL_POINT,
)
