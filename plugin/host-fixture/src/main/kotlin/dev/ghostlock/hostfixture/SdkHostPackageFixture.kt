package dev.ghostlock.hostfixture

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.ConfigurationCommitResult
import com.ghostlock.plugin.api.v2.ConfigurationCreate
import com.ghostlock.plugin.api.v2.ConfigurationDeleteResult
import com.ghostlock.plugin.api.v2.ConfigurationDocument
import com.ghostlock.plugin.api.v2.ConfigurationEncodingResult
import com.ghostlock.plugin.api.v2.ConfigurationExportResult
import com.ghostlock.plugin.api.v2.ConfigurationExportSink
import com.ghostlock.plugin.api.v2.ConfigurationImportResult
import com.ghostlock.plugin.api.v2.ConfigurationImportSource
import com.ghostlock.plugin.api.v2.ConfigurationIssue
import com.ghostlock.plugin.api.v2.ConfigurationPreferenceResult
import com.ghostlock.plugin.api.v2.ConfigurationPreferenceUpdate
import com.ghostlock.plugin.api.v2.ConfigurationQuery
import com.ghostlock.plugin.api.v2.ConfigurationRecord
import com.ghostlock.plugin.api.v2.ConfigurationRecordId
import com.ghostlock.plugin.api.v2.ConfigurationRecordState
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationRepository
import com.ghostlock.plugin.api.v2.ConfigurationRepositoryContext
import com.ghostlock.plugin.api.v2.ConfigurationRepositoryFactory
import com.ghostlock.plugin.api.v2.ConfigurationRunDecodeContext
import com.ghostlock.plugin.api.v2.ConfigurationRunDecoder
import com.ghostlock.plugin.api.v2.ConfigurationSelectionRequest
import com.ghostlock.plugin.api.v2.ConfigurationSelectionResult
import com.ghostlock.plugin.api.v2.ConfigurationStorageResult
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import com.ghostlock.plugin.api.v2.ConfigurationUpdate
import com.ghostlock.plugin.api.v2.ConfigurationVerification
import com.ghostlock.plugin.api.v2.ConfigurationOrigin
import com.ghostlock.plugin.api.v2.HostConfigurationAttribution
import com.ghostlock.plugin.api.v2.FrozenConfigurationSnapshot
import com.ghostlock.plugin.api.v2.GhostLockOperation
import com.ghostlock.plugin.api.v2.GhostLockOperationSurface
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationOutcome.Completed
import com.ghostlock.plugin.api.v2.ExternalEffectState
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginLogEvent
import com.ghostlock.plugin.api.v2.PluginLogLevel
import com.ghostlock.plugin.api.v2.PluginLogOrigin
import com.ghostlock.plugin.api.v2.RequestSlot
import com.ghostlock.plugin.api.v2.RunDocument
import com.ghostlock.plugin.api.v2.SourceContext
import com.ghostlock.plugin.api.v2.SourceOpenInput
import com.ghostlock.plugin.api.v2.SourceResult
import com.ghostlock.plugin.api.v2.TargetFingerprint
import com.ghostlock.plugin.api.v2.ConsumerInputAssembler
import com.ghostlock.plugin.api.v2.ConsumerOptions
import com.ghostlock.plugin.ui.v2.ConsumerOptionsSession
import com.ghostlock.plugin.ui.v2.ConsumerUiContext
import com.ghostlock.plugin.ui.v2.ConsumerUiFactory
import com.ghostlock.plugin.ui.v2.InteractiveConfigurationSource
import com.ghostlock.plugin.ui.v2.InteractiveConfigurationSourceFactory
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val PLUGIN_ID = "dev.ghostlock.hostfixture"

@Serializable
data class HostFixtureProfile(val value: String) : ConfigurationDocument

@Serializable
data class HostFixtureRequest(
    @RequestSlot("profile") val profile: ConfigurationRef<HostFixtureProfile>,
    @RunDocument(fromRef = "profile") val document: HostFixtureProfile?,
)

@GhostLockOperationSurface(localId = "attack", displayNameKey = "fixture.attack")
interface HostFixtureOperations {
    @GhostLockOperation(localId = "run", displayNameKey = "fixture.run", domains = [com.ghostlock.plugin.api.v2.ExecutionDomain.HOST])
    suspend fun run(request: HostFixtureRequest): OperationOutcome<String>
}

class HostFixtureRunService(private val plugin: PluginContext) : HostFixtureOperations, AutoCloseable {
    override suspend fun run(request: HostFixtureRequest): OperationOutcome<String> {
        val profile = requireNotNull(request.document) { "run request was not hydrated" }
        plugin.logs.emit(PluginLogEvent(PluginLogLevel.INFO, PluginLogOrigin.PLUGIN, "FIXTURE_RUN", profile.value))
        return Completed("ran:${profile.value}", ExternalEffectState.NONE)
    }

    override fun close() {
        plugin.logs.emit(PluginLogEvent(PluginLogLevel.INFO, PluginLogOrigin.PLUGIN, "FIXTURE_RUN_CLOSED", "closed"))
    }
}

data class HostFixtureOptions(val marker: String) : ConsumerOptions

class HostFixtureConsumerAssembler(private val plugin: PluginContext) : ConsumerInputAssembler<HostFixtureRequest> {
    override fun build(
        sources: Map<com.ghostlock.plugin.api.v2.RequestSlotId, com.ghostlock.plugin.api.v2.SelectedSourceInput>,
        options: ConsumerOptions,
    ): HostFixtureRequest {
        require(options is HostFixtureOptions)
        plugin.logs.emit(PluginLogEvent(PluginLogLevel.DEBUG, PluginLogOrigin.PLUGIN, "FIXTURE_ASSEMBLED", options.marker))
        val input = sources.getValue(com.ghostlock.plugin.api.v2.RequestSlotId("profile"))
            as com.ghostlock.plugin.api.v2.SelectedSourceInput.Configuration
        @Suppress("UNCHECKED_CAST")
        return HostFixtureRequest(input.ref as ConfigurationRef<HostFixtureProfile>, document = null)
    }
}

class HostFixtureConsumerUiFactory(private val plugin: PluginContext) : ConsumerUiFactory {
    override fun create(context: ConsumerUiContext): ConsumerOptionsSession = object : ConsumerOptionsSession {
        @Composable
        override fun Content() = Unit
        override fun options(): ConsumerOptions = HostFixtureOptions("integration")
        override fun close() {
            plugin.logs.emit(
                PluginLogEvent(PluginLogLevel.INFO, PluginLogOrigin.PLUGIN, "FIXTURE_CONSUMER_UI_CLOSED", "closed"),
            )
        }
    }
}

class HostFixtureSourceFactory(private val plugin: PluginContext) :
    InteractiveConfigurationSourceFactory<HostFixtureProfile> {
    override val outputClass: KClass<HostFixtureProfile> = HostFixtureProfile::class

    override fun open(input: SourceOpenInput, context: SourceContext): InteractiveConfigurationSource<HostFixtureProfile> =
        object : InteractiveConfigurationSource<HostFixtureProfile> {
            @Composable
            override fun Content() = Unit
            override suspend fun produce(): SourceResult<HostFixtureProfile> =
                SourceResult.Complete(HostFixtureProfile("loaded-profile"), emptyList())
            override fun close() {
                plugin.logs.emit(
                    PluginLogEvent(PluginLogLevel.INFO, PluginLogOrigin.PLUGIN, "FIXTURE_SOURCE_CLOSED", input.slot.id),
                )
            }
        }
}

class HostFixtureRepositoryFactory(private val plugin: PluginContext) :
    ConfigurationRepositoryFactory<HostFixtureProfile> {
    override val typeId = ConfigurationTypeId(PLUGIN_ID, "profile")
    override val documentClass: KClass<HostFixtureProfile> = HostFixtureProfile::class

    override fun createRepository(context: ConfigurationRepositoryContext): ConfigurationRepository<HostFixtureProfile> =
        HostFixtureRepository(context, plugin, typeId)

    override fun createRunDecoder(context: ConfigurationRunDecodeContext): ConfigurationRunDecoder<HostFixtureProfile> =
        object : ConfigurationRunDecoder<HostFixtureProfile> {
            override val typeId = this@HostFixtureRepositoryFactory.typeId
            override val documentClass = this@HostFixtureRepositoryFactory.documentClass
            override fun decode(snapshot: FrozenConfigurationSnapshot): HostFixtureProfile {
                plugin.logs.emit(
                    PluginLogEvent(PluginLogLevel.INFO, PluginLogOrigin.PLUGIN, "FIXTURE_RUN_DECODED", snapshot.ref.recordId.value),
                )
                return Json.decodeFromString(snapshot.bytes.decodeToString())
            }
            override fun close() {
                plugin.logs.emit(PluginLogEvent(PluginLogLevel.INFO, PluginLogOrigin.PLUGIN, "FIXTURE_DECODER_CLOSED", "closed"))
            }
        }
}

private class HostFixtureRepository(
    private val context: ConfigurationRepositoryContext,
    private val plugin: PluginContext,
    override val typeId: ConfigurationTypeId,
) : ConfigurationRepository<HostFixtureProfile> {
    override val documentClass: KClass<HostFixtureProfile> = HostFixtureProfile::class
    private val records = MutableStateFlow<List<ConfigurationRecord<HostFixtureProfile>>>(emptyList())

    override fun observe(query: ConfigurationQuery): Flow<List<ConfigurationRecord<HostFixtureProfile>>> =
        records.asStateFlow()

    override suspend fun read(ref: ConfigurationRef<HostFixtureProfile>): HostFixtureProfile =
        decode(requireNotNull(context.storage.read(ref)) { "fixture record missing" })

    override suspend fun create(
        request: ConfigurationCreate<HostFixtureProfile>,
        attribution: HostConfigurationAttribution,
    ): ConfigurationCommitResult<HostFixtureProfile> {
        plugin.logs.emit(
            PluginLogEvent(
                PluginLogLevel.INFO,
                PluginLogOrigin.PLUGIN,
                "FIXTURE_REPOSITORY_CREATE",
                "origin=${attribution.origin};target=${request.target};state=${request.state}",
            ),
        )
        val bytes = Json.encodeToString(request.document).encodeToByteArray()
        val stage = context.storage.stage(typeId, null)
        return try {
            stage.sink.write(bytes, 0, bytes.size)
            when (val committed = stage.commit(
                com.ghostlock.plugin.api.v2.ConfigurationPublication(
                    previous = null,
                    displayName = request.displayName,
                    target = request.target,
                    state = request.state,
                    origin = attribution.origin,
                    available = true,
                    verification = ConfigurationVerification.UNVERIFIED,
                    repositoryMetadata = null,
                ),
            )) {
                is ConfigurationStorageResult.Published -> {
                    @Suppress("UNCHECKED_CAST")
                    val ref = committed.ref as ConfigurationRef<HostFixtureProfile>
                    records.value = listOf(
                        ConfigurationRecord(
                            ref = ref,
                            origin = attribution.origin,
                            displayName = request.displayName,
                            available = true,
                            state = request.state,
                            target = request.target,
                        ),
                    )
                    ConfigurationCommitResult.Committed(ref, emptyList())
                }
                is ConfigurationStorageResult.Conflict -> ConfigurationCommitResult.Failed("CONFLICT", "unexpected create conflict")
                is ConfigurationStorageResult.Failed -> ConfigurationCommitResult.Failed(committed.code, "fixture storage failed")
            }
        } catch (error: Throwable) {
            ConfigurationCommitResult.Failed("FIXTURE_COMMIT", error.message ?: "fixture failure")
        } finally {
            stage.close()
        }
    }

    override suspend fun update(
        request: ConfigurationUpdate<HostFixtureProfile>,
        attribution: HostConfigurationAttribution,
    ): ConfigurationCommitResult<HostFixtureProfile> =
        ConfigurationCommitResult.Failed("UNUSED", "fixture update is outside this scenario")

    override suspend fun fork(
        ref: ConfigurationRef<HostFixtureProfile>,
        attribution: HostConfigurationAttribution,
    ): ConfigurationCommitResult<HostFixtureProfile> =
        ConfigurationCommitResult.Failed("UNUSED", "fixture fork is outside this scenario")

    override suspend fun delete(ref: ConfigurationRef<HostFixtureProfile>): ConfigurationDeleteResult =
        ConfigurationDeleteResult.Missing(ref)

    override suspend fun import(
        source: ConfigurationImportSource,
        attribution: HostConfigurationAttribution,
    ): ConfigurationImportResult<HostFixtureProfile> =
        ConfigurationImportResult.Failed("UNUSED", "fixture import is outside this scenario")

    override suspend fun export(
        ref: ConfigurationRef<HostFixtureProfile>,
        sink: ConfigurationExportSink,
    ): ConfigurationExportResult = ConfigurationExportResult.Failed("UNUSED", "fixture export is outside this scenario")

    override suspend fun resolve(request: ConfigurationSelectionRequest): ConfigurationSelectionResult<HostFixtureProfile> =
        when (request) {
            is ConfigurationSelectionRequest.Pinned -> records.value.singleOrNull { it.ref == request.ref }
                ?.let { ConfigurationSelectionResult.Selected(it.ref) }
                ?: ConfigurationSelectionResult.Blocked("FIXTURE_MISSING", "fixture reference is unavailable")
            is ConfigurationSelectionRequest.Auto -> ConfigurationSelectionResult.NoCandidate
        }

    override suspend fun setPreferred(
        request: ConfigurationPreferenceUpdate<HostFixtureProfile>,
    ): ConfigurationPreferenceResult<HostFixtureProfile> = ConfigurationPreferenceResult.Updated(request.expectedRevision + 1)

    override fun decode(snapshot: FrozenConfigurationSnapshot): HostFixtureProfile =
        Json.decodeFromString(snapshot.bytes.decodeToString())

    override fun encode(document: HostFixtureProfile, sink: com.ghostlock.plugin.api.v2.ConfigurationBytesSink): ConfigurationEncodingResult {
        val bytes = Json.encodeToString(document).encodeToByteArray()
        sink.write(bytes, 0, bytes.size)
        return ConfigurationEncodingResult.Encoded
    }

    override fun close() {
        plugin.logs.emit(PluginLogEvent(PluginLogLevel.INFO, PluginLogOrigin.PLUGIN, "FIXTURE_REPOSITORY_CLOSED", "closed"))
    }
}
