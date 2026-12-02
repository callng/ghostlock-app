package com.ghostlock.plugin.host.v2

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.remember
import com.ghostlock.plugin.api.v2.ConfigurationSourceFactory
import com.ghostlock.plugin.api.v2.ConfigurationRepository
import com.ghostlock.plugin.api.v2.ConfigurationDocument
import com.ghostlock.plugin.api.v2.ConfigurationCreate
import com.ghostlock.plugin.api.v2.ConfigurationCommitResult
import com.ghostlock.plugin.api.v2.ConfigurationIssue
import com.ghostlock.plugin.api.v2.ConfigurationRecordState
import com.ghostlock.plugin.api.v2.ConfigurationVerification
import com.ghostlock.plugin.api.v2.ConfigurationOrigin
import com.ghostlock.plugin.api.v2.HostConfigurationAttribution
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationImportSource
import com.ghostlock.plugin.api.v2.ConfigurationImportResult
import com.ghostlock.plugin.api.v2.ConfigurationSelectionRequest
import com.ghostlock.plugin.api.v2.ConfigurationSelectionResult
import com.ghostlock.plugin.api.v2.ArtifactIngestResult
import com.ghostlock.plugin.api.v2.ConsumerInputAssembler
import com.ghostlock.plugin.api.v2.ConsumerOptions
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.OperationExecutor
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginFailurePhase
import com.ghostlock.plugin.api.v2.RequestSlotDescriptor
import com.ghostlock.plugin.api.v2.SelectedSourceInput
import com.ghostlock.plugin.api.v2.SourceArtifact
import com.ghostlock.plugin.api.v2.SourceContext
import com.ghostlock.plugin.api.v2.SourceOpenInput
import com.ghostlock.plugin.api.v2.SourceResult
import com.ghostlock.plugin.api.v2.TargetFingerprint
import com.ghostlock.plugin.core.v2.ConfigurationSourceBeanModel
import com.ghostlock.plugin.core.v2.ConsumerExtensionBeanModel
import com.ghostlock.plugin.core.v2.ModuleLoadingModel
import com.ghostlock.plugin.ui.v2.ConsumerModalContentFactory
import com.ghostlock.plugin.ui.v2.ConsumerModalContentSession
import com.ghostlock.plugin.ui.v2.ConsumerOptionsSession
import com.ghostlock.plugin.ui.v2.ConsumerUiContext
import com.ghostlock.plugin.ui.v2.ConsumerUiFactory
import com.ghostlock.plugin.ui.v2.InteractiveConfigurationSourceFactory
import com.ghostlock.plugin.ui.v2.InteractiveConfigurationSource
import com.ghostlock.plugin.ui.v2.PluginNavigation
import com.ghostlock.plugin.ui.v2.PluginUiContext
import java.lang.reflect.Constructor
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first

enum class PluginUiRole { CONSUMER, CONFIGURATION_SOURCE }

data class PluginUiEntry(val role: PluginUiRole, val exactRef: ExactExtensionRef)

sealed interface PluginUiSession : AutoCloseable {
    val entry: PluginUiEntry
}

interface ConsumerPluginUiSession : PluginUiSession {
    fun requestSlots(executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain): List<RequestSlotDescriptor>
    fun options(): ConsumerOptions
    fun assemble(sources: Map<com.ghostlock.plugin.api.v2.RequestSlotId, SelectedSourceInput>): Any
    fun request(sources: Map<com.ghostlock.plugin.api.v2.RequestSlotId, SelectedSourceInput>): Any
}

interface ConfigurationSourceUiSession : PluginUiSession {
    suspend fun produce(): SourceResult<Any>
}

sealed interface SourcePublicationResult {
    data class ConfigurationPublished(
        val slot: com.ghostlock.plugin.api.v2.RequestSlotId,
        val ref: ConfigurationRef<*>,
        val state: ConfigurationRecordState,
        val verification: ConfigurationVerification,
        val issues: List<ConfigurationIssue>,
        val completedInput: SelectedSourceInput.Configuration?,
    ) : SourcePublicationResult
    data class ArtifactPublished(
        val slot: com.ghostlock.plugin.api.v2.RequestSlotId,
        val ref: com.ghostlock.plugin.api.v2.ArtifactRef,
    ) : SourcePublicationResult {
        val completedInput: SelectedSourceInput.Artifact get() = SelectedSourceInput.Artifact(ref)
    }
    data class Rejected(val code: String, val issues: List<ConfigurationIssue> = emptyList()) : SourcePublicationResult
    data class Failed(val code: String) : SourcePublicationResult
    data object Cancelled : SourcePublicationResult
}

class PluginUiBusyException(message: String) : IllegalStateException(message)

class PluginUiHost private constructor(
    private val owner: PluginRuntimeSet,
    private val extensions: PluginExtensionRuntime,
    private val services: PluginServiceRuntime,
    private val contexts: PluginRuntimeContextFactory,
    internal val dataRuntime: PluginDataRuntime,
    private val navigation: PluginNavigation,
    private val consumers: List<CoreRuntimeContribution>,
    private val sources: List<CoreRuntimeContribution>,
    private val failures: List<PluginFailure>,
) : AutoCloseable {
    private val sessions = LinkedHashSet<OwnedPluginUiSession>()
    private var openCalls = 0
    private var state = UiOwnerState.OPEN

    fun entries(): List<PluginUiEntry> = synchronized(this) {
        requireOpen("list Consumer entries")
        Collections.unmodifiableList(consumers.map { PluginUiEntry(PluginUiRole.CONSUMER, it.exactRef()) })
    }

    fun failures(): List<PluginFailure> = synchronized(this) {
        requireOpen("list UI failures")
        Collections.unmodifiableList(failures.toList())
    }

    fun sourceEntries(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
    ): List<PluginUiEntry> =
        synchronized(this) {
            requireOpen("list source entries")
            val slot = requireConsumerSlot(consumer, slotId, executionDomain)
            sources.filter { sourceMatches(it, slot, executionDomain) }
                .map { PluginUiEntry(PluginUiRole.CONFIGURATION_SOURCE, it.exactRef()) }
        }

    fun openConsumer(exactRef: ExactExtensionRef): ConsumerPluginUiSession {
        val contribution = beginOpen("open Consumer session") {
            extensions.requireCoreContribution(exactRef).also {
                require(it.model.point == CONSUMER_POINT) { "exact extension reference is not a Consumer" }
                require(consumers.contains(it)) { "Consumer is not admitted by this UI Host" }
            }
        }
        var scope: ScopedServiceContainer? = null
        val acquired = ArrayList<AutoCloseable>()
        try {
            val moduleId = contribution.uiRuntimeId()
            scope = services.openScope(com.ghostlock.plugin.api.v2.ServiceScope.UI_SESSION)
            val plugin = contexts.context(moduleId, scope.runtimeScope)
            val properties = contribution.properties as ConsumerExtensionBeanModel
            val assemblerClass = modulesClass(moduleId, properties.inputAssemblerClass)
            require(ConsumerInputAssembler::class.java.isAssignableFrom(assemblerClass)) {
                "${properties.inputAssemblerClass} does not implement ConsumerInputAssembler"
            }
            val assembler = construct(assemblerClass, plugin) as ConsumerInputAssembler<*>
            val uiContext = ConsumerUiContextImpl(plugin, exactRef, navigation)
            val optionsFactoryClass = modulesClass(moduleId, properties.optionsFactoryClass)
            require(ConsumerUiFactory::class.java.isAssignableFrom(optionsFactoryClass)) {
                "${properties.optionsFactoryClass} does not implement ConsumerUiFactory"
            }
            val optionsFactory = construct(optionsFactoryClass, plugin) as ConsumerUiFactory
            val options = optionsFactory.create(uiContext)
            acquired += options
            val rootOperation = com.ghostlock.plugin.api.v2.OperationRef(
                com.ghostlock.plugin.api.v2.OperationSurfaceId(
                    properties.rootOperation.surfaceId.pluginId,
                    properties.rootOperation.surfaceId.localId,
                ),
                com.ghostlock.plugin.api.v2.OperationId(properties.rootOperation.operationId),
            )
            val operationDescriptor = owner.operations.runtime(rootOperation.surfaceId).descriptor.operations
                .singleOrNull { it.ref == rootOperation }
                ?: error("Consumer root operation is not admitted")
            val modal = properties.modalContentFactoryClass?.let { className ->
                val modalClass = modulesClass(moduleId, className)
                require(ConsumerModalContentFactory::class.java.isAssignableFrom(modalClass)) {
                    "$className does not implement ConsumerModalContentFactory"
                }
                (construct(modalClass, plugin) as ConsumerModalContentFactory).create(uiContext).also(acquired::add)
            }
            val owned = OwnedConsumerSession(
                this,
                PluginUiEntry(PluginUiRole.CONSUMER, exactRef),
                assembler,
                options,
                modal,
                operationDescriptor,
                scope,
            )
            register(owned)
            acquired.clear()
            scope = null
            return owned
        } catch (error: Throwable) {
            closeAcquired(acquired, scope, error.unwrapInvocation())
            throw error.unwrapInvocation()
        } finally {
            finishOpen()
        }
    }

    fun openSource(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        exactRef: ExactExtensionRef,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
        target: TargetFingerprint?,
    ): ConfigurationSourceUiSession {
        val slot = requireConsumerSlot(consumer, slotId, executionDomain)
        val contribution = beginOpen("open configuration source") {
            extensions.requireCoreContribution(exactRef).also {
                require(it.model.point == CONFIGURATION_SOURCE_POINT) {
                    "exact extension reference is not a configuration source"
                }
                require(sources.contains(it) && sourceMatches(it, slot, executionDomain)) {
                    "configuration source is not admitted for this request slot"
                }
            }
        }
        var scope: ScopedServiceContainer? = null
        var sourceSession: AutoCloseable? = null
        var executor: AutoCloseable? = null
        try {
            val moduleId = contribution.uiRuntimeId()
            scope = services.openScope(com.ghostlock.plugin.api.v2.ServiceScope.UI_SESSION)
            val plugin = contexts.context(moduleId, scope.runtimeScope)
            val sourceContext = SourceContextImpl(
                exactRef,
                plugin,
                dataRuntime.sourceOperationExecutor(
                    exactRef,
                    (contribution.properties as ConfigurationSourceBeanModel).domains
                        .mapTo(linkedSetOf()) { com.ghostlock.plugin.api.v2.ExecutionDomain.valueOf(it.name) },
                ),
            )
            executor = sourceContext.executor as? AutoCloseable
            val implementation = modulesClass(moduleId, requireNotNull(contribution.model.implementationClass))
            require(ConfigurationSourceFactory::class.java.isAssignableFrom(implementation)) {
                "${implementation.name} does not implement ConfigurationSourceFactory"
            }
            @Suppress("UNCHECKED_CAST")
            val factory = construct(implementation, plugin) as ConfigurationSourceFactory<Any>
            validateFactoryOutput(contribution, slot, factory.outputClass.java)
            val uiFactory = factory as? InteractiveConfigurationSourceFactory<Any>
                ?: error("package configuration sources must use InteractiveConfigurationSourceFactory")
            val opened = uiFactory.open(SourceOpenInput(slot, target), sourceContext)
            sourceSession = opened
            val owned = OwnedConfigurationSourceSession(
                this,
                PluginUiEntry(PluginUiRole.CONFIGURATION_SOURCE, exactRef),
                opened,
                (contribution.properties as ConfigurationSourceBeanModel),
                target,
                slot,
                factory.outputClass.java,
                executor,
                scope,
            )
            register(owned)
            sourceSession = null
            executor = null
            scope = null
            return owned
        } catch (error: Throwable) {
            closeAcquired(listOfNotNull(sourceSession, executor), scope, error.unwrapInvocation())
            throw error.unwrapInvocation()
        } finally {
            finishOpen()
        }
    }

    suspend fun completeSource(
        session: ConfigurationSourceUiSession,
        confirmWarnings: suspend (List<ConfigurationIssue>) -> Boolean,
    ): SourcePublicationResult {
        val owned = requireOwned(session) as? OwnedConfigurationSourceSession
            ?: throw IllegalArgumentException("source session is not owned by this UI Host")
        return owned.withCompletion {
            when (val result = owned.produceWithinCompletion()) {
                SourceResult.Cancelled -> SourcePublicationResult.Cancelled
                is SourceResult.Failed -> SourcePublicationResult.Failed(result.code)
                is SourceResult.Complete -> publishComplete(owned, result.value, result.issues, confirmWarnings)
                is SourceResult.Partial -> {
                    val value = result.value ?: return@withCompletion SourcePublicationResult.Rejected(
                        "SOURCE_PARTIAL_HAS_NO_VALUE", result.issues,
                    )
                    publishPartial(owned, value, result.issues, confirmWarnings)
                }
            }
        }
    }

    /** Accept an existing Host-managed input without opening a package source session. */
    suspend fun useExistingInput(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
        input: SelectedSourceInput,
    ): SourcePublicationResult {
        val slot = requireConsumerSlot(consumer, slotId, executionDomain)
        return when (input) {
            is SelectedSourceInput.Configuration -> {
                val repository = configurationRepositoryForSlot(slot)
                    ?: return SourcePublicationResult.Rejected("EXISTING_CONFIGURATION_SLOT_MISMATCH")
                when (val selection = repository.resolve(ConfigurationSelectionRequest.Pinned(input.ref))) {
                    is ConfigurationSelectionResult.Selected -> SourcePublicationResult.ConfigurationPublished(
                        com.ghostlock.plugin.api.v2.RequestSlotId(slot.id),
                        selection.ref,
                        ConfigurationRecordState.READY,
                        repository.observe(com.ghostlock.plugin.api.v2.ConfigurationQuery.All)
                            .first()
                            .singleOrNull { it.ref == selection.ref }
                            ?.verification ?: ConfigurationVerification.UNVERIFIED,
                        emptyList(),
                        SelectedSourceInput.Configuration(selection.ref),
                    )
                    is ConfigurationSelectionResult.Blocked -> SourcePublicationResult.Rejected(selection.code)
                    is ConfigurationSelectionResult.NeedsChoice -> SourcePublicationResult.Rejected("EXISTING_CONFIGURATION_NEEDS_CHOICE")
                    ConfigurationSelectionResult.NoCandidate -> SourcePublicationResult.Rejected("EXISTING_CONFIGURATION_UNAVAILABLE")
                }
            }
            is SelectedSourceInput.Artifact -> {
                val kind = artifactKindForSlot(slot)
                    ?: return SourcePublicationResult.Rejected("EXISTING_ARTIFACT_SLOT_MISMATCH")
                val record = dataRuntime.artifacts.observe(kind).first().singleOrNull { it.ref == input.ref && it.available }
                    ?: return SourcePublicationResult.Rejected("EXISTING_ARTIFACT_UNAVAILABLE")
                SourcePublicationResult.ArtifactPublished(
                    com.ghostlock.plugin.api.v2.RequestSlotId(slot.id), record.ref,
                )
            }
        }
    }

    /** Creates a Host-attributed fork for an exact configuration request slot. */
    suspend fun forkInput(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
        ref: ConfigurationRef<*>,
    ): SourcePublicationResult {
        val slot = requireConsumerSlot(consumer, slotId, executionDomain)
        val repository = configurationRepositoryForSlot(slot)
            ?: return SourcePublicationResult.Rejected("FORK_CONFIGURATION_SLOT_MISMATCH")
        if (ref.typeId != repository.typeId) {
            return SourcePublicationResult.Rejected("FORK_CONFIGURATION_TYPE_MISMATCH")
        }
        return when (val result = dataRuntime.forkConfiguration(ref)) {
            is ConfigurationCommitResult.Committed -> {
                val record = repository.observe(com.ghostlock.plugin.api.v2.ConfigurationQuery.All)
                    .first()
                    .singleOrNull { it.ref == result.ref }
                    ?: return SourcePublicationResult.Failed("CONFIGURATION_FORK_NOT_PUBLISHED")
                SourcePublicationResult.ConfigurationPublished(
                    com.ghostlock.plugin.api.v2.RequestSlotId(slot.id),
                    record.ref,
                    record.state,
                    record.verification,
                    result.issues,
                    if (record.available && record.state == ConfigurationRecordState.READY) {
                        SelectedSourceInput.Configuration(record.ref)
                    } else {
                        null
                    },
                )
            }
            is ConfigurationCommitResult.RevisionConflict -> SourcePublicationResult.Failed("CONFIGURATION_REVISION_CONFLICT")
            is ConfigurationCommitResult.Rejected -> SourcePublicationResult.Rejected("CONFIGURATION_REJECTED", result.issues)
            is ConfigurationCommitResult.Failed -> SourcePublicationResult.Failed(result.code)
        }
    }

    /** Lists READY exact-type records and exact-kind artifacts for the generated slot. */
    suspend fun existingInputs(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
        target: TargetFingerprint? = null,
    ): List<SelectedSourceInput> {
        val slot = requireConsumerSlot(consumer, slotId, executionDomain)
        val inputs = ArrayList<SelectedSourceInput>()
        configurationRepositoryForSlot(slot)?.let { repository ->
            val query = if (target == null) com.ghostlock.plugin.api.v2.ConfigurationQuery.All
            else com.ghostlock.plugin.api.v2.ConfigurationQuery.ForTarget(target)
            repository.observe(query).first()
                .filter { it.available && it.state == ConfigurationRecordState.READY }
                .forEach { inputs += SelectedSourceInput.Configuration(it.ref) }
        }
        artifactKindForSlot(slot)?.let { kind ->
            dataRuntime.artifacts.observe(kind).first()
                .filter { it.available }
                .forEach { inputs += SelectedSourceInput.Artifact(it.ref) }
        }
        return java.util.List.copyOf(inputs)
    }

    /** Import configuration data directly through its type owner, without a package source UI. */
    suspend fun importInput(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
        source: ConfigurationImportSource,
    ): SourcePublicationResult {
        val slot = requireConsumerSlot(consumer, slotId, executionDomain)
        val repository = configurationRepositoryForSlot(slot)
            ?: return SourcePublicationResult.Rejected("IMPORT_CONFIGURATION_SLOT_MISMATCH")
        val origin = when (source) {
            is ConfigurationImportSource.Readable -> ConfigurationOrigin.UserImport(null)
            is ConfigurationImportSource.PackageResource -> ConfigurationOrigin.Package(source.ref)
        }
        return when (val result = repository.import(
            source,
            HostConfigurationAttribution(origin),
        )) {
            is ConfigurationImportResult.Imported -> useExistingInput(
                consumer,
                slotId,
                executionDomain,
                SelectedSourceInput.Configuration(result.ref),
            )
            is ConfigurationImportResult.Rejected -> SourcePublicationResult.Rejected("IMPORT_CONFIGURATION_REJECTED", result.issues)
            is ConfigurationImportResult.Failed -> SourcePublicationResult.Failed(result.code)
            ConfigurationImportResult.Cancelled -> SourcePublicationResult.Cancelled
        }
    }

    /** Import artifact bytes through the Host picker and ArtifactManager. */
    suspend fun importArtifact(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
    ): SourcePublicationResult {
        val slot = requireConsumerSlot(consumer, slotId, executionDomain)
        val kind = artifactKindForSlot(slot)
            ?: return SourcePublicationResult.Rejected("IMPORT_ARTIFACT_SLOT_MISMATCH")
        val ref = dataRuntime.artifacts.import(kind) ?: return SourcePublicationResult.Cancelled
        return useExistingInput(
            consumer,
            slotId,
            executionDomain,
            SelectedSourceInput.Artifact(ref),
        )
    }

    private fun requireConsumerSlot(
        consumer: ConsumerPluginUiSession,
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
    ): RequestSlotDescriptor {
        val owned = requireOwned(consumer) as? OwnedConsumerSession
            ?: throw IllegalArgumentException("Consumer session is not owned by this UI Host")
        return owned.requireSlot(slotId, executionDomain)
    }

    @Suppress("UNCHECKED_CAST")
    private fun configurationRepositoryForSlot(
        slot: RequestSlotDescriptor,
    ): ConfigurationRepository<ConfigurationDocument>? {
        val output = slot.type as? com.ghostlock.plugin.api.v2.OperationType.ConfigurationRefType ?: return null
        val type = output.valueType
        val repository = extensions.coreContributions(CONFIGURATION_REPOSITORY_POINT).singleOrNull {
            val properties = it.properties as? com.ghostlock.plugin.core.v2.ConfigurationRepositoryBeanModel
                ?: return@singleOrNull false
            it.owner.plugin.identity.pluginId == type.pluginId &&
                it.owner.module.id == type.moduleId && properties.documentClass == type.className
        } ?: return null
        return dataRuntime.configurationRepository(ConfigurationTypeId(type.pluginId, repository.model.id))
            as ConfigurationRepository<ConfigurationDocument>
    }

    private fun artifactKindForSlot(slot: RequestSlotDescriptor): String? {
        if (slot.type !is com.ghostlock.plugin.api.v2.OperationType.ArtifactRefType) return null
        return slot.artifactKind
    }

    private suspend fun publishComplete(
        session: OwnedConfigurationSourceSession,
        value: Any,
        issues: List<ConfigurationIssue>,
        confirmWarnings: suspend (List<ConfigurationIssue>) -> Boolean,
    ): SourcePublicationResult {
        if (issues.isNotEmpty() && !confirmWarnings(issues)) {
            return SourcePublicationResult.Rejected("SOURCE_WARNING_REJECTED", issues)
        }
        if (!session.outputClass.isInstance(value)) return SourcePublicationResult.Rejected("SOURCE_OUTPUT_TYPE_MISMATCH")
        return publishValue(session, value, ConfigurationRecordState.READY, issues)
    }

    private suspend fun publishPartial(
        session: OwnedConfigurationSourceSession,
        value: Any,
        issues: List<ConfigurationIssue>,
        confirmWarnings: suspend (List<ConfigurationIssue>) -> Boolean,
    ): SourcePublicationResult {
        if (issues.isNotEmpty() && !confirmWarnings(issues)) {
            return SourcePublicationResult.Rejected("SOURCE_WARNING_REJECTED", issues)
        }
        if (session.properties.outputKind == "ARTIFACT") {
            return SourcePublicationResult.Rejected("PARTIAL_ARTIFACT_NOT_PUBLISHED", issues)
        }
        if (!session.outputClass.isInstance(value)) return SourcePublicationResult.Rejected("SOURCE_OUTPUT_TYPE_MISMATCH")
        return publishValue(session, value, ConfigurationRecordState.DRAFT, issues)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun publishValue(
        session: OwnedConfigurationSourceSession,
        value: Any,
        state: ConfigurationRecordState,
        issues: List<ConfigurationIssue>,
    ): SourcePublicationResult {
        val properties = session.properties
        if (properties.outputKind == "ARTIFACT") {
            val artifact = value as? SourceArtifact ?: return SourcePublicationResult.Rejected("SOURCE_OUTPUT_TYPE_MISMATCH")
            if (artifact.kind != properties.artifactKind) return SourcePublicationResult.Rejected("SOURCE_ARTIFACT_KIND_MISMATCH")
            return when (val ingested = dataRuntime.artifacts.ingest(
                artifact.kind, artifact.displayName, artifact.mediaType, artifact.payload,
            )) {
                is ArtifactIngestResult.Committed -> SourcePublicationResult.ArtifactPublished(
                    com.ghostlock.plugin.api.v2.RequestSlotId(session.slot.id), ingested.ref,
                )
                is ArtifactIngestResult.Failed -> SourcePublicationResult.Failed(ingested.code)
            }
        }
        val type = requireNotNull(properties.configurationTypeId)
        val repository = dataRuntime.configurationRepository(ConfigurationTypeId(type.ownerPluginId, type.localId))
            as ConfigurationRepository<ConfigurationDocument>
        val result = repository.create(
            ConfigurationCreate(
                document = value as ConfigurationDocument,
                displayName = session.entry.exactRef.extensionId,
                target = session.target,
                state = state,
            ),
            HostConfigurationAttribution(ConfigurationOrigin.Provider(session.entry.exactRef)),
        )
        return when (result) {
            is ConfigurationCommitResult.Committed -> SourcePublicationResult.ConfigurationPublished(
                com.ghostlock.plugin.api.v2.RequestSlotId(session.slot.id),
                result.ref,
                state,
                result.verification,
                result.issues,
                if (state == ConfigurationRecordState.READY) SelectedSourceInput.Configuration(result.ref) else null,
            )
            is ConfigurationCommitResult.RevisionConflict -> SourcePublicationResult.Failed("CONFIGURATION_REVISION_CONFLICT")
            is ConfigurationCommitResult.Rejected -> SourcePublicationResult.Rejected("CONFIGURATION_REJECTED", result.issues)
            is ConfigurationCommitResult.Failed -> SourcePublicationResult.Failed(result.code)
        }
    }

    @Composable
    fun Content(session: PluginUiSession) {
        val owned = requireOwned(session)
        val attachment = remember(owned) { owned.reserveAttachment() }
        DisposableEffect(attachment) { onDispose { attachment.close() } }
        owned.content()
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                UiOwnerState.CLOSED -> return
                UiOwnerState.CLOSING -> throw PluginUiBusyException("UI Host close is already in progress")
                UiOwnerState.OPEN -> Unit
            }
            if (openCalls != 0 || sessions.isNotEmpty()) {
                throw PluginUiBusyException("UI Host still has $openCalls open call(s) and ${sessions.size} active session(s)")
            }
            state = UiOwnerState.CLOSING
        }
        owner.uiHostClosed(this)
    }

    internal fun sessionClosed(session: OwnedPluginUiSession) = synchronized(this) {
        check(sessions.remove(session)) { "UI session is not owned by this Host" }
        session.finishClose()
    }

    internal fun runtimeUnregistered() = synchronized(this) {
        check(state == UiOwnerState.CLOSING)
        state = UiOwnerState.CLOSED
        dataRuntime.releaseUiLease()
    }

    private fun beginOpen(action: String, select: () -> CoreRuntimeContribution): CoreRuntimeContribution = synchronized(this) {
        requireOpen(action)
        openCalls++
        try {
            select()
        } catch (error: Throwable) {
            openCalls--
            throw error
        }
    }

    private fun finishOpen() = synchronized(this) {
        check(openCalls > 0)
        openCalls--
    }

    private fun register(session: OwnedPluginUiSession) = synchronized(this) {
        requireOpen("register UI session")
        sessions += session
    }

    private fun requireOwned(session: PluginUiSession): OwnedPluginUiSession {
        val owned = session as? OwnedPluginUiSession ?: error("UI session was not created by this Host")
        synchronized(this) {
            requireOpen("compose plugin UI")
            require(owned.host === this && owned in sessions) { "UI session belongs to another Host" }
        }
        return owned
    }

    private fun requireOpen(action: String) {
        check(state == UiOwnerState.OPEN) { "cannot $action after UI Host close begins" }
    }

    private fun modulesClass(moduleId: RuntimeModuleId, className: String): Class<*> = owner.modules.requireOwnedClass(moduleId, className)

    private fun construct(type: Class<*>, plugin: PluginContext): Any {
        val constructor = pluginContextConstructor(type)
        return constructor.newInstance(plugin).unwrapFactory()
    }

    private fun sourceMatches(
        contribution: CoreRuntimeContribution,
        slot: RequestSlotDescriptor,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
    ): Boolean {
        val source = contribution.properties as? ConfigurationSourceBeanModel ?: return false
        if (executionDomain.name !in source.domains.map { it.name }) return false
        return when (val output = slot.type) {
            is com.ghostlock.plugin.api.v2.OperationType.ConfigurationRefType -> {
                val sourceType = source.configurationTypeId ?: return false
                val repository = extensions.coreContributions(CONFIGURATION_REPOSITORY_POINT).singleOrNull {
                    val properties = it.properties as? com.ghostlock.plugin.core.v2.ConfigurationRepositoryBeanModel
                        ?: return@singleOrNull false
                    it.owner.plugin.identity.pluginId == sourceType.ownerPluginId &&
                        it.model.id == sourceType.localId && properties.documentClass == output.valueType.className &&
                        it.owner.module.id == output.valueType.moduleId
                }
                source.outputKind == "CONFIGURATION" &&
                    sourceType.ownerPluginId == output.valueType.pluginId && repository != null
            }
            is com.ghostlock.plugin.api.v2.OperationType.ArtifactRefType ->
                source.outputKind == "ARTIFACT" && source.artifactKind == slot.artifactKind
            else -> false
        }
    }

    private fun validateFactoryOutput(
        contribution: CoreRuntimeContribution,
        slot: RequestSlotDescriptor,
        outputClass: Class<*>,
    ) {
        when (val output = slot.type) {
            is com.ghostlock.plugin.api.v2.OperationType.ConfigurationRefType -> {
                val source = contribution.properties as ConfigurationSourceBeanModel
                val sourceType = requireNotNull(source.configurationTypeId)
                val repository = extensions.coreContributions(CONFIGURATION_REPOSITORY_POINT).singleOrNull {
                    val properties = it.properties as com.ghostlock.plugin.core.v2.ConfigurationRepositoryBeanModel
                    it.owner.plugin.identity.pluginId == sourceType.ownerPluginId &&
                        it.model.id == sourceType.localId
                } ?: error("configuration source has no exact document repository")
                val properties = repository.properties as com.ghostlock.plugin.core.v2.ConfigurationRepositoryBeanModel
                    val owner = repository.uiRuntimeId()
                val exactDocument = modulesClass(owner, properties.documentClass)
                require(sourceType.ownerPluginId == output.valueType.pluginId &&
                    sourceType.localId == repository.model.id &&
                    properties.documentClass == output.valueType.className && output.valueType.moduleId == owner.moduleId &&
                    outputClass === exactDocument) { "source factory output class differs from the exact configuration repository document" }
            }
            is com.ghostlock.plugin.api.v2.OperationType.ArtifactRefType -> require(outputClass === SourceArtifact::class.java) {
                "artifact source factory output class must be SourceArtifact"
            }
            else -> error("source output must match a generated configuration or artifact slot")
        }
    }

    companion object {
        internal fun open(
            owner: PluginRuntimeSet,
            modules: PluginModuleRuntime,
            extensions: PluginExtensionRuntime,
            services: PluginServiceRuntime,
            contexts: PluginRuntimeContextFactory,
            dataRuntime: PluginDataRuntime,
            navigation: PluginNavigation,
        ): PluginUiHost {
            val failures = ArrayList<PluginFailure>()
            fun admit(point: String, role: PluginUiRole): List<CoreRuntimeContribution> =
                extensions.coreContributions(point).mapNotNull { contribution ->
                    try {
                        when (role) {
                            PluginUiRole.CONSUMER -> admitConsumer(modules, contribution)
                            PluginUiRole.CONFIGURATION_SOURCE -> admitSource(modules, extensions, contexts, contribution)
                        }
                        contribution
                    } catch (error: Throwable) {
                        val failure = contexts.failure(
                            contribution.uiRuntimeId(),
                            "${contribution.model.point}/${contribution.model.id}",
                            PluginFailurePhase.VALIDATE,
                            error.unwrapInvocation(),
                        )
                        if (contribution.owner.module.loading == ModuleLoadingModel.OPTIONAL) {
                            failures += failure
                            null
                        } else {
                            throw failure
                        }
                    }
                }
            val consumers = admit(CONSUMER_POINT, PluginUiRole.CONSUMER)
            val sources = admit(CONFIGURATION_SOURCE_POINT, PluginUiRole.CONFIGURATION_SOURCE)
            return PluginUiHost(owner, extensions, services, contexts, dataRuntime, navigation, consumers, sources, failures)
        }

        private fun admitConsumer(modules: PluginModuleRuntime, contribution: CoreRuntimeContribution) {
            val properties = contribution.properties as? ConsumerExtensionBeanModel
                ?: error("Consumer contribution has invalid properties")
            require(contribution.model.implementationClass == null) {
                "Consumer assembler authority is inputAssemblerClass only"
            }
            val module = contribution.uiRuntimeId()
            require(ConsumerInputAssembler::class.java.isAssignableFrom(modules.requireOwnedClass(module, properties.inputAssemblerClass)))
            require(ConsumerUiFactory::class.java.isAssignableFrom(modules.requireOwnedClass(module, properties.optionsFactoryClass)))
            properties.modalContentFactoryClass?.let {
                require(ConsumerModalContentFactory::class.java.isAssignableFrom(modules.requireOwnedClass(module, it)))
            }
        }

        private fun admitSource(
            modules: PluginModuleRuntime,
            extensions: PluginExtensionRuntime,
            contexts: PluginRuntimeContextFactory,
            contribution: CoreRuntimeContribution,
        ) {
            val properties = contribution.properties as? ConfigurationSourceBeanModel
                ?: error("configuration source contribution has invalid properties")
            val className = requireNotNull(contribution.model.implementationClass)
            val implementation = modules.requireOwnedClass(contribution.uiRuntimeId(), className)
            require(ConfigurationSourceFactory::class.java.isAssignableFrom(implementation)) {
                "$className does not implement ConfigurationSourceFactory"
            }
            require(InteractiveConfigurationSourceFactory::class.java.isAssignableFrom(implementation)) {
                "$className must implement InteractiveConfigurationSourceFactory"
            }
            val constructor = pluginContextConstructor(implementation)
            val factory = constructor.newInstance(contexts.context(contribution.uiRuntimeId(), null))
                as ConfigurationSourceFactory<*>
            try {
                val outputClass = factory.outputClass.java
                when (properties.outputKind) {
                    "CONFIGURATION" -> {
                        val type = requireNotNull(properties.configurationTypeId)
                        val repository = extensions.coreContributions(CONFIGURATION_REPOSITORY_POINT).singleOrNull {
                            it.owner.plugin.identity.pluginId == type.ownerPluginId && it.model.id == type.localId
                        } ?: error("configuration source has no exact document repository")
                        val repositoryModel = repository.properties as com.ghostlock.plugin.core.v2.ConfigurationRepositoryBeanModel
                        val exactDocument = modules.requireOwnedClass(repository.uiRuntimeId(), repositoryModel.documentClass)
                        require(outputClass === exactDocument) {
                            "configuration source output class differs from its exact repository document"
                        }
                    }
                    "ARTIFACT" -> require(outputClass === SourceArtifact::class.java) {
                        "artifact source output class must be SourceArtifact"
                    }
                    else -> error("configuration source output kind is unsupported")
                }
            } finally {
                (factory as? AutoCloseable)?.close()
            }
        }
    }
}

private class OwnedConsumerSession(
    host: PluginUiHost,
    entry: PluginUiEntry,
    private val assembler: ConsumerInputAssembler<*>,
    private val options: ConsumerOptionsSession,
    private val modal: ConsumerModalContentSession?,
    private val rootOperation: com.ghostlock.plugin.api.v2.OperationDescriptor,
    scope: ScopedServiceContainer,
) : OwnedPluginUiSession(host, entry, listOfNotNull(options, modal), null, scope), ConsumerPluginUiSession {
    override fun requestSlots(
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
    ): List<RequestSlotDescriptor> {
        check(executionDomain in rootOperation.domains) {
            "Consumer root operation is unavailable in $executionDomain"
        }
        return java.util.List.copyOf(rootOperation.requestSlots)
    }

    fun requireSlot(
        slotId: com.ghostlock.plugin.api.v2.RequestSlotId,
        executionDomain: com.ghostlock.plugin.api.v2.ExecutionDomain,
    ): RequestSlotDescriptor {
        val slot = requestSlots(executionDomain).singleOrNull { it.id == slotId.value }
        return requireNotNull(slot) { "request slot is not declared by the Consumer root operation" }
    }

    override fun options(): ConsumerOptions = options.options()

    @Suppress("UNCHECKED_CAST")
    override fun assemble(sources: Map<com.ghostlock.plugin.api.v2.RequestSlotId, SelectedSourceInput>): Any =
        assembler.build(sources, options.options())

    override fun request(sources: Map<com.ghostlock.plugin.api.v2.RequestSlotId, SelectedSourceInput>): Any =
        assemble(sources)

    @Composable
    override fun content() {
        options.Content()
        modal?.Content()
    }
}

private class OwnedConfigurationSourceSession(
    host: PluginUiHost,
    entry: PluginUiEntry,
    private val source: InteractiveConfigurationSource<Any>,
    val properties: ConfigurationSourceBeanModel,
    val target: TargetFingerprint?,
    val slot: RequestSlotDescriptor,
    val outputClass: Class<*>,
    executor: AutoCloseable?,
    scope: ScopedServiceContainer,
) : OwnedPluginUiSession(host, entry, listOfNotNull(source), executor, scope), ConfigurationSourceUiSession {
    private val produceMutex = Mutex()
    private var activeJob: Job? = null

    suspend fun <T> withCompletion(block: suspend () -> T): T = produceMutex.withLock {
        requireOpen("complete source output")
        val job = currentCoroutineContext().job
        synchronized(this) { activeJob = job }
        try {
            block()
        } finally {
            synchronized(this) { if (activeJob === job) activeJob = null }
        }
    }

    override suspend fun produce(): SourceResult<Any> = withCompletion { produceWithinCompletion() }

    suspend fun produceWithinCompletion(): SourceResult<Any> {
        requireOpen("produce source output")
        return try {
            val result = source.produce()
            if (isClosing()) SourceResult.Cancelled else result
        } catch (_: CancellationException) {
            SourceResult.Cancelled
        } catch (_: Exception) {
            SourceResult.Failed("SOURCE_PRODUCTION_FAILED", "source production failed")
        }
    }

    @Composable
    override fun content() {
        source.Content()
    }

    override fun cancelActiveWork() {
        val job = synchronized(this) { activeJob } ?: return
        runBlocking { job.cancelAndJoin() }
    }
}

private enum class UiOwnerState { OPEN, CLOSING, CLOSED }

internal abstract class OwnedPluginUiSession(
    val host: PluginUiHost,
    final override val entry: PluginUiEntry,
    private val pluginOwners: List<AutoCloseable>,
    private val childExecutor: AutoCloseable?,
    private val scope: ScopedServiceContainer,
) : PluginUiSession {
    private var state = UiOwnerState.OPEN
    private var attachments = 0

    fun reserveAttachment(): UiAttachmentLease = synchronized(this) {
        requireOpen("attach plugin UI")
        attachments++
        UiAttachmentLease(this)
    }

    fun releaseAttachment() = synchronized(this) {
        check(attachments > 0)
        attachments--
    }

    protected fun requireOpen(action: String) = synchronized(this) {
        check(state == UiOwnerState.OPEN) { "cannot $action after UI session close begins" }
    }

    protected fun isClosing(): Boolean = synchronized(this) { state != UiOwnerState.OPEN }

    protected open fun cancelActiveWork() = Unit

    @Composable
    abstract fun content()

    override fun close() {
        synchronized(this) {
            when (state) {
                UiOwnerState.CLOSED -> return
                UiOwnerState.CLOSING -> throw PluginUiBusyException("UI session close is already in progress")
                UiOwnerState.OPEN -> Unit
            }
            if (attachments != 0) throw PluginUiBusyException("UI session is still composed")
            state = UiOwnerState.CLOSING
        }
        cancelActiveWork()
        val failures = ArrayList<Throwable>()
        closeInto(childExecutor, failures)
        pluginOwners.asReversed().forEach { closeInto(it, failures) }
        closeInto(scope, failures)
        host.sessionClosed(this)
        if (failures.isNotEmpty()) {
            val primary = failures.first()
            failures.drop(1).forEach(primary::addSuppressed)
            throw primary
        }
    }

    fun finishClose() = synchronized(this) {
        check(state == UiOwnerState.CLOSING)
        state = UiOwnerState.CLOSED
    }
}

internal class UiAttachmentLease(private val owner: OwnedPluginUiSession) : RememberObserver, AutoCloseable {
    private var closed = false
    override fun onRemembered() = Unit
    override fun onForgotten() = close()
    override fun onAbandoned() = close()
    override fun close() {
        val release = synchronized(this) {
            if (closed) false else { closed = true; true }
        }
        if (release) owner.releaseAttachment()
    }
}

private data class ConsumerUiContextImpl(
    override val plugin: PluginContext,
    override val extension: ExactExtensionRef,
    override val navigation: PluginNavigation,
) : ConsumerUiContext

private data class SourceContextImpl(
    override val identity: ExactExtensionRef,
    override val plugin: PluginContext,
    override val executor: OperationExecutor,
) : SourceContext

private const val CONSUMER_POINT = "ghostlock.consumer"
private const val CONFIGURATION_SOURCE_POINT = "ghostlock.configurationSource"
private const val CONFIGURATION_REPOSITORY_POINT = "ghostlock.configurationRepository"
private fun pluginContextConstructor(type: Class<*>): Constructor<*> {
    val constructors = type.constructors.filter { constructor ->
        Modifier.isPublic(constructor.modifiers) && constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
    }
    require(constructors.size == 1 && type.constructors.size == 1) {
        "${type.name} must have exactly one public (PluginContext) constructor"
    }
    return constructors.single()
}

private fun CoreRuntimeContribution.uiRuntimeId() =
    RuntimeModuleId(owner.plugin.identity.pluginId, owner.module.id)

private fun Any?.unwrapFactory(): Any = requireNotNull(this) { "factory constructor returned null" }

private fun Throwable.unwrapInvocation(): Throwable =
    (this as? InvocationTargetException)?.targetException ?: this

private fun closeAcquired(owners: List<AutoCloseable>, scope: ScopedServiceContainer?, original: Throwable) {
    owners.forEach { owner ->
        try { owner.close() } catch (cleanup: Throwable) { original.addSuppressed(cleanup) }
    }
    try { scope?.close() } catch (cleanup: Throwable) { original.addSuppressed(cleanup) }
}

private fun closeInto(owner: AutoCloseable?, failures: MutableList<Throwable>) {
    if (owner == null) return
    try { owner.close() } catch (error: Throwable) { failures += error }
}
