package com.ghostlock.plugin.api.v2

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable
data class ConfigurationTypeId(
    val ownerPluginId: String,
    val localId: String,
) {
    init {
        ApiValidation.stableCode(ownerPluginId, "ownerPluginId")
        ApiValidation.stableCode(localId, "localId")
    }
}

@Serializable
data class ConfigurationRecordId(
    val value: String,
) {
    init {
        ApiValidation.stableCode(value, "value")
    }
}

data class ExactExtensionRef(
    val plugin: PluginIdentity,
    val moduleId: String,
    val extensionPointId: String,
    val extensionId: String,
) {
    init {
        ApiValidation.manifestId(moduleId, "moduleId")
        ApiValidation.manifestId(extensionPointId, "extensionPointId")
        ApiValidation.manifestId(extensionId, "extensionId")
    }

    fun stable(): StableExtensionRef = StableExtensionRef(
        plugin.id,
        moduleId,
        extensionPointId,
        extensionId,
    )
}

data class StableExtensionRef(
    val pluginId: String,
    val moduleId: String,
    val extensionPointId: String,
    val extensionId: String,
) {
    init {
        ApiValidation.manifestId(pluginId, "pluginId")
        ApiValidation.manifestId(moduleId, "moduleId")
        ApiValidation.manifestId(extensionPointId, "extensionPointId")
        ApiValidation.manifestId(extensionId, "extensionId")
    }
}

data class PluginResourceRef(
    val plugin: PluginIdentity,
    val moduleId: String,
    val resourceId: String,
) {
    init {
        ApiValidation.manifestId(moduleId, "moduleId")
        ApiValidation.manifestId(resourceId, "resourceId")
    }
}

@Serializable
data class ConfigurationRef<T : Any>(
    val recordId: ConfigurationRecordId,
    val typeId: ConfigurationTypeId,
    val payloadDigest: String,
) {
    init {
        ApiValidation.sha256(payloadDigest)
    }
}

data class ConfigurationIssue(
    val code: String,
    val message: String,
) {
    init {
        ApiValidation.stableCode(code, "code")
        ApiValidation.technicalDetail(message)
    }
}

interface ConfigurationType<T : Any> {
    val id: ConfigurationTypeId
    val valueClass: KClass<T>

    fun validate(value: T): List<ConfigurationIssue>
}

sealed interface ConfigurationOrigin {
    data class Package(val resource: PluginResourceRef) : ConfigurationOrigin
    data class UserImport(val importer: ExactExtensionRef?) : ConfigurationOrigin
    data class Preparation(val tool: ExactExtensionRef) : ConfigurationOrigin
    data class UserFork(val source: ConfigurationRecordId) : ConfigurationOrigin
    data class UserCreated(val owner: ExactExtensionRef?) : ConfigurationOrigin
}

enum class ConfigurationExchangeDirection {
    IMPORT,
    EXPORT,
}

data class ConfigurationExchangeEntry(
    val extension: ExactExtensionRef,
    val typeId: ConfigurationTypeId,
    val direction: ConfigurationExchangeDirection,
)

sealed interface ConfigurationImportOutcome<out T : Any> {
    data class Imported<T : Any>(val ref: ConfigurationRef<T>) : ConfigurationImportOutcome<T>

    data class Unsupported(val reason: String) : ConfigurationImportOutcome<Nothing> {
        init {
            ApiValidation.technicalDetail(reason)
        }
    }

    data class Failed(
        val code: String,
        val message: String,
    ) : ConfigurationImportOutcome<Nothing> {
        init {
            ApiValidation.stableCode(code, "code")
            ApiValidation.technicalDetail(message)
        }
    }

    data object Cancelled : ConfigurationImportOutcome<Nothing>
}

data class ConfigurationSelectionKey(
    val backend: StableExtensionRef,
    val slotId: String,
) {
    init {
        ApiValidation.stableCode(slotId, "slotId")
    }
}

data class ConfigurationSelection(
    val key: ConfigurationSelectionKey,
    val ref: ConfigurationRef<*>?,
    val revision: Long,
) {
    init {
        require(revision >= 0) { "revision must not be negative" }
    }
}

data class ConfigurationRecord<T : Any>(
    val ref: ConfigurationRef<T>,
    val origin: ConfigurationOrigin,
    val displayName: String,
    val available: Boolean,
) {
    init {
        ApiValidation.text(displayName, "displayName")
    }
}

class ConfigurationSnapshot(
    val ref: ConfigurationRef<*>,
    val mediaType: String,
    jsonBytes: ByteArray,
) {
    private val bytes = jsonBytes.clone()

    val jsonBytes: ByteArray
        get() = bytes.clone()

    init {
        ApiValidation.stableCode(mediaType, "mediaType")
    }

    operator fun component1(): ConfigurationRef<*> = ref

    operator fun component2(): String = mediaType

    operator fun component3(): ByteArray = jsonBytes

    fun copy(
        ref: ConfigurationRef<*> = this.ref,
        mediaType: String = this.mediaType,
        jsonBytes: ByteArray = this.jsonBytes,
    ): ConfigurationSnapshot = ConfigurationSnapshot(ref, mediaType, jsonBytes)

    override fun equals(other: Any?): Boolean =
        other is ConfigurationSnapshot &&
            ref == other.ref &&
            mediaType == other.mediaType &&
            bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * (31 * ref.hashCode() + mediaType.hashCode()) + bytes.contentHashCode()

    override fun toString(): String =
        "ConfigurationSnapshot(ref=$ref, mediaType=$mediaType, jsonBytes=${bytes.contentToString()})"
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult
    data class Conflict(val reason: String) : DeleteResult {
        init {
            ApiValidation.technicalDetail(reason)
        }
    }

    data class Missing(val recordId: ConfigurationRecordId) : DeleteResult
}

sealed interface SelectResult {
    data class Selected(val selection: ConfigurationSelection) : SelectResult
    data class RevisionConflict(val current: ConfigurationSelection) : SelectResult
    data class Unavailable(val ref: ConfigurationRef<*>) : SelectResult
}

interface ConfigurationManager {
    fun <T : Any> observe(type: ConfigurationType<T>): Flow<List<ConfigurationRecord<T>>>

    fun exchanges(typeId: ConfigurationTypeId): List<ConfigurationExchangeEntry>

    suspend fun <T : Any> import(
        type: ConfigurationType<T>,
        importer: ExactExtensionRef,
    ): ConfigurationImportOutcome<T>

    suspend fun export(
        ref: ConfigurationRef<*>,
        exporter: ExactExtensionRef,
    ): ExportResult

    suspend fun <T : Any> load(ref: ConfigurationRef<T>): T

    suspend fun <T : Any> save(
        type: ConfigurationType<T>,
        value: T,
        displayName: String,
    ): ConfigurationRef<T>

    suspend fun <T : Any> fork(ref: ConfigurationRef<T>): ConfigurationRef<T>

    suspend fun delete(ref: ConfigurationRef<*>): DeleteResult

    suspend fun selection(key: ConfigurationSelectionKey): ConfigurationSelection

    suspend fun select(
        key: ConfigurationSelectionKey,
        expectedRevision: Long,
        ref: ConfigurationRef<*>?,
    ): SelectResult

    suspend fun snapshot(ref: ConfigurationRef<*>): ConfigurationSnapshot
}

@Serializable
data class ArtifactRef(
    val id: String,
    val kind: String,
    val digest: String,
) {
    init {
        ApiValidation.stableCode(id, "id")
        ApiValidation.stableCode(kind, "kind")
        ApiValidation.sha256(digest)
    }
}

sealed interface ArtifactOrigin {
    data class Package(val resource: PluginResourceRef) : ArtifactOrigin
    data class UserImport(val importer: ExactExtensionRef?) : ArtifactOrigin
    data class Preparation(val tool: ExactExtensionRef) : ArtifactOrigin
    data class UserCreated(val owner: ExactExtensionRef?) : ArtifactOrigin
    data class Derived(
        val source: ArtifactRef,
        val producer: ExactExtensionRef,
    ) : ArtifactOrigin
}

data class ArtifactRecord(
    val ref: ArtifactRef,
    val origin: ArtifactOrigin,
    val displayName: String,
    val mediaType: String,
    val available: Boolean,
) {
    init {
        ApiValidation.text(displayName, "displayName")
        ApiValidation.stableCode(mediaType, "mediaType")
    }
}

sealed interface ArtifactDeleteResult {
    data object Deleted : ArtifactDeleteResult

    data class Conflict(val reason: String) : ArtifactDeleteResult {
        init {
            ApiValidation.technicalDetail(reason)
        }
    }

    data class Missing(val artifactId: String) : ArtifactDeleteResult {
        init {
            ApiValidation.stableCode(artifactId, "artifactId")
        }
    }
}

interface ArtifactReader : AutoCloseable {
    val size: Long

    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

interface ArtifactWriter : AutoCloseable {
    fun write(buffer: ByteArray, offset: Int, length: Int)

    fun finish(): Long
}

interface ReadablePayload {
    fun open(): ArtifactReader
}

interface ArtifactSnapshot : AutoCloseable {
    val ref: ArtifactRef
    val mediaType: String
    val size: Long
    val digest: String
    val source: ReadablePayload
}

interface ArtifactManager {
    fun observe(kind: String): Flow<List<ArtifactRecord>>

    suspend fun import(kind: String): ArtifactRef?

    suspend fun open(ref: ArtifactRef): ArtifactReader

    suspend fun export(ref: ArtifactRef): Boolean

    suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot

    suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult
}

interface ConfigurationImporter<T : Any> {
    val type: ConfigurationType<T>

    suspend fun import(input: ArtifactReader): ImportResult<T>
}

interface ConfigurationExporter<T : Any> {
    val type: ConfigurationType<T>

    suspend fun export(value: T, output: ArtifactWriter): ExportResult
}

sealed interface ImportResult<out T : Any> {
    data class Success<T : Any>(
        val value: T,
        val displayName: String,
    ) : ImportResult<T> {
        init {
            ApiValidation.text(displayName, "displayName")
        }
    }

    data class Unsupported(val reason: String) : ImportResult<Nothing> {
        init {
            ApiValidation.technicalDetail(reason)
        }
    }

    data class Failed(
        val code: String,
        val message: String,
    ) : ImportResult<Nothing> {
        init {
            ApiValidation.stableCode(code, "code")
            ApiValidation.technicalDetail(message)
        }
    }

    data object Cancelled : ImportResult<Nothing>
}

sealed interface ExportResult {
    data class Success(val bytesWritten: Long) : ExportResult {
        init {
            require(bytesWritten >= 0) { "bytesWritten must not be negative" }
        }
    }

    data class Failed(
        val code: String,
        val message: String,
    ) : ExportResult {
        init {
            ApiValidation.stableCode(code, "code")
            ApiValidation.technicalDetail(message)
        }
    }

    data object Cancelled : ExportResult
}

interface PreparationRequest {
    val configurationInputs: List<ConfigurationRef<*>>
    val artifactInputs: List<ArtifactRef>
}

interface PreparationTool : AutoCloseable {
    fun execute(context: PreparationContext, request: Any): PreparationResult

    fun requestStop()
}

class PreparedConfiguration(
    val typeId: ConfigurationTypeId,
    jsonBytes: ByteArray,
    val payloadDigest: String,
    val selectKey: ConfigurationSelectionKey?,
    val expectedSelectionRevision: Long?,
) {
    private val bytes = jsonBytes.clone()

    val jsonBytes: ByteArray
        get() = bytes.clone()

    init {
        ApiValidation.sha256(payloadDigest)
        require((selectKey == null) == (expectedSelectionRevision == null)) {
            "selection key and expected revision must be supplied together"
        }
        require(expectedSelectionRevision == null || expectedSelectionRevision >= 0) {
            "expectedSelectionRevision must not be negative"
        }
    }

    operator fun component1(): ConfigurationTypeId = typeId

    operator fun component2(): ByteArray = jsonBytes

    operator fun component3(): String = payloadDigest

    operator fun component4(): ConfigurationSelectionKey? = selectKey

    operator fun component5(): Long? = expectedSelectionRevision

    fun copy(
        typeId: ConfigurationTypeId = this.typeId,
        jsonBytes: ByteArray = this.jsonBytes,
        payloadDigest: String = this.payloadDigest,
        selectKey: ConfigurationSelectionKey? = this.selectKey,
        expectedSelectionRevision: Long? = this.expectedSelectionRevision,
    ): PreparedConfiguration = PreparedConfiguration(
        typeId,
        jsonBytes,
        payloadDigest,
        selectKey,
        expectedSelectionRevision,
    )

    override fun equals(other: Any?): Boolean =
        other is PreparedConfiguration &&
            typeId == other.typeId &&
            bytes.contentEquals(other.bytes) &&
            payloadDigest == other.payloadDigest &&
            selectKey == other.selectKey &&
            expectedSelectionRevision == other.expectedSelectionRevision

    override fun hashCode(): Int {
        var result = typeId.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + payloadDigest.hashCode()
        result = 31 * result + (selectKey?.hashCode() ?: 0)
        return 31 * result + (expectedSelectionRevision?.hashCode() ?: 0)
    }

    override fun toString(): String =
        "PreparedConfiguration(typeId=$typeId, jsonBytes=${bytes.contentToString()}, " +
            "payloadDigest=$payloadDigest, selectKey=$selectKey, " +
            "expectedSelectionRevision=$expectedSelectionRevision)"
}

enum class PreparationCompletion {
    SUCCESS,
    FAILED,
    CANCELLED,
    UNKNOWN,
}

data class PreparedArtifact(
    val stagingToken: String,
    val kind: String,
    val mediaType: String,
    val expectedDigest: String,
) {
    init {
        ApiValidation.stableCode(stagingToken, "stagingToken")
        ApiValidation.stableCode(kind, "kind")
        ApiValidation.stableCode(mediaType, "mediaType")
        ApiValidation.sha256(expectedDigest)
    }
}

class PreparationResult(
    val completion: PreparationCompletion,
    configurations: List<PreparedConfiguration>,
    artifacts: List<PreparedArtifact>,
    val report: Any?,
) {
    val configurations: List<PreparedConfiguration> = java.util.List.copyOf(configurations)
    val artifacts: List<PreparedArtifact> = java.util.List.copyOf(artifacts)

    operator fun component1(): PreparationCompletion = completion

    operator fun component2(): List<PreparedConfiguration> = configurations

    operator fun component3(): List<PreparedArtifact> = artifacts

    operator fun component4(): Any? = report

    fun copy(
        completion: PreparationCompletion = this.completion,
        configurations: List<PreparedConfiguration> = this.configurations,
        artifacts: List<PreparedArtifact> = this.artifacts,
        report: Any? = this.report,
    ): PreparationResult = PreparationResult(completion, configurations, artifacts, report)

    override fun equals(other: Any?): Boolean =
        other is PreparationResult &&
            completion == other.completion &&
            configurations == other.configurations &&
            artifacts == other.artifacts &&
            report == other.report

    override fun hashCode(): Int {
        var result = completion.hashCode()
        result = 31 * result + configurations.hashCode()
        result = 31 * result + artifacts.hashCode()
        return 31 * result + (report?.hashCode() ?: 0)
    }

    override fun toString(): String =
        "PreparationResult(completion=$completion, configurations=$configurations, " +
            "artifacts=$artifacts, report=$report)"
}

interface PreparationArtifactWriter : AutoCloseable {
    fun write(buffer: ByteArray, offset: Int, length: Int)

    fun seal(): PreparedArtifact
}

interface PreparationContext {
    val plugin: PluginContext

    fun invokeOperation(
        executionDomain: ExecutionDomain,
        call: OperationCall,
    ): OperationCallResult

    fun <T : Any> inputConfiguration(
        ref: ConfigurationRef<T>,
        type: ConfigurationType<T>,
    ): T

    fun inputArtifact(ref: ArtifactRef): ArtifactReader

    fun <T : Any> configuration(
        type: ConfigurationType<T>,
        value: T,
        selectKey: ConfigurationSelectionKey? = null,
        expectedSelectionRevision: Long? = null,
    ): PreparedConfiguration

    fun artifact(kind: String, mediaType: String): PreparationArtifactWriter
}

data class PreparationEntry(
    val extension: ExactExtensionRef,
    val requestClass: KClass<*>,
    val reportClass: KClass<*>?,
)

sealed interface PreparationSessionState {
    data object Starting : PreparationSessionState
    data object Executing : PreparationSessionState
    data object StopRequested : PreparationSessionState
    data class Terminal(val result: PreparationTerminal) : PreparationSessionState
}

sealed interface PreparationTerminal {
    class Succeeded(
        configurations: List<ConfigurationRef<*>>,
        artifacts: List<ArtifactRef>,
        val report: Any?,
    ) : PreparationTerminal {
        val configurations: List<ConfigurationRef<*>> = java.util.List.copyOf(configurations)
        val artifacts: List<ArtifactRef> = java.util.List.copyOf(artifacts)

        operator fun component1(): List<ConfigurationRef<*>> = configurations

        operator fun component2(): List<ArtifactRef> = artifacts

        operator fun component3(): Any? = report

        fun copy(
            configurations: List<ConfigurationRef<*>> = this.configurations,
            artifacts: List<ArtifactRef> = this.artifacts,
            report: Any? = this.report,
        ): Succeeded = Succeeded(configurations, artifacts, report)

        override fun equals(other: Any?): Boolean =
            other is Succeeded &&
                configurations == other.configurations &&
                artifacts == other.artifacts &&
                report == other.report

        override fun hashCode(): Int {
            var result = configurations.hashCode()
            result = 31 * result + artifacts.hashCode()
            return 31 * result + (report?.hashCode() ?: 0)
        }

        override fun toString(): String =
            "Succeeded(configurations=$configurations, artifacts=$artifacts, report=$report)"
    }

    data class NotPublished(
        val completion: PreparationCompletion,
        val code: String,
        val message: String,
        val report: Any?,
    ) : PreparationTerminal {
        init {
            require(completion != PreparationCompletion.SUCCESS) {
                "not-published completion must not be SUCCESS"
            }
            ApiValidation.stableCode(code, "code")
            ApiValidation.technicalDetail(message)
        }
    }
}

interface PreparationSession : AutoCloseable {
    val state: StateFlow<PreparationSessionState>

    suspend fun await(): PreparationTerminal

    fun requestStop()
}

interface PreparationManager {
    fun entries(): List<PreparationEntry>

    fun start(tool: ExactExtensionRef, request: PreparationRequest): PreparationSession
}

interface RunArtifact {
    val ref: ArtifactRef
    val verifiedPath: String
}

enum class FrozenRefStatus {
    MATCH,
    MISSING,
    TYPE_MISMATCH,
    DIGEST_MISMATCH,
}

interface RunResources {
    val executionDomain: ExecutionDomain

    fun checkConfiguration(
        ref: ConfigurationRef<*>,
        expectedValueType: PluginTypeId,
    ): FrozenRefStatus

    fun checkArtifact(ref: ArtifactRef): FrozenRefStatus

    fun <T : Any> configuration(
        ref: ConfigurationRef<T>,
        type: ConfigurationType<T>,
    ): T

    fun artifact(ref: ArtifactRef): RunArtifact
}

interface RunSessionStopHandler {
    fun requestStop()
}
