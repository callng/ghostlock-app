package com.ghostlock.plugin.api.v2

import kotlinx.coroutines.flow.Flow
import kotlin.reflect.KClass

enum class ConfigurationRecordState { READY, DRAFT }
enum class ConfigurationVerification { UNVERIFIED, VERIFIED }

sealed interface ConfigurationQuery {
    data object All : ConfigurationQuery
    data class ForTarget(val target: TargetFingerprint) : ConfigurationQuery
    data class WithState(val state: ConfigurationRecordState) : ConfigurationQuery
}

data class ConfigurationCreate<T : ConfigurationDocument>(
    val document: T,
    val displayName: String,
    val target: TargetFingerprint? = null,
    val state: ConfigurationRecordState = ConfigurationRecordState.READY,
)

data class ConfigurationUpdate<T : ConfigurationDocument>(
    val ref: ConfigurationRef<T>,
    val expectedRevision: Long,
    val document: T,
    val displayName: String,
    val target: TargetFingerprint? = null,
    val state: ConfigurationRecordState = ConfigurationRecordState.READY,
) {
    init {
        require(expectedRevision >= 0)
    }
}

/** Host-owned provenance supplied with each write; a source result cannot choose its own origin. */
data class HostConfigurationAttribution(val origin: ConfigurationOrigin)

sealed interface ConfigurationCommitResult<out T : ConfigurationDocument> {
    data class Committed<T : ConfigurationDocument>(
        val ref: ConfigurationRef<T>,
        val issues: List<ConfigurationIssue>,
        val verification: ConfigurationVerification = ConfigurationVerification.UNVERIFIED,
    ) : ConfigurationCommitResult<T>
    data class RevisionConflict(val current: ConfigurationRef<*>) : ConfigurationCommitResult<Nothing>
    data class Rejected(val issues: List<ConfigurationIssue>) : ConfigurationCommitResult<Nothing>
    data class Failed(val code: String, val message: String) : ConfigurationCommitResult<Nothing>
}

sealed interface ConfigurationDeleteResult {
    data object Deleted : ConfigurationDeleteResult
    data class Conflict(val reason: String) : ConfigurationDeleteResult
    data class Missing(val ref: ConfigurationRef<*>) : ConfigurationDeleteResult
}

sealed interface ConfigurationImportSource {
    data class Readable(val name: String, val payload: ReadablePayload) : ConfigurationImportSource
    data class PackageResource(val ref: PluginResourceRef) : ConfigurationImportSource
}

sealed interface ConfigurationImportResult<out T : ConfigurationDocument> {
    data class Imported<T : ConfigurationDocument>(val ref: ConfigurationRef<T>) : ConfigurationImportResult<T>
    data class Rejected(val issues: List<ConfigurationIssue>) : ConfigurationImportResult<Nothing>
    data class Failed(val code: String, val message: String) : ConfigurationImportResult<Nothing>
    data object Cancelled : ConfigurationImportResult<Nothing>
}

fun interface ConfigurationExportSink {
    suspend fun write(displayName: String, mediaType: String, payload: ReadablePayload): Boolean
}

sealed interface ConfigurationExportResult {
    data object Exported : ConfigurationExportResult
    data object Cancelled : ConfigurationExportResult
    data class Failed(val code: String, val message: String) : ConfigurationExportResult
}

sealed interface ConfigurationSelectionRequest {
    data class Pinned(val ref: ConfigurationRef<*>) : ConfigurationSelectionRequest
    data class Auto(val target: TargetFingerprint) : ConfigurationSelectionRequest
}

sealed interface ConfigurationSelectionResult<out T : ConfigurationDocument> {
    data class Selected<T : ConfigurationDocument>(val ref: ConfigurationRef<T>) : ConfigurationSelectionResult<T>
    data class NeedsChoice<T : ConfigurationDocument>(val candidates: List<ConfigurationRef<T>>) : ConfigurationSelectionResult<T>
    data object NoCandidate : ConfigurationSelectionResult<Nothing>
    data class Blocked(val code: String, val message: String) : ConfigurationSelectionResult<Nothing>
}

data class ConfigurationPreferenceUpdate<T : ConfigurationDocument>(
    val target: TargetFingerprint,
    val expectedRevision: Long,
    val ref: ConfigurationRef<T>?,
) {
    init {
        require(expectedRevision >= 0)
    }
}

sealed interface ConfigurationPreferenceResult<out T : ConfigurationDocument> {
    data class Updated<T : ConfigurationDocument>(val revision: Long) : ConfigurationPreferenceResult<T>
    data class RevisionConflict<T : ConfigurationDocument>(val current: ConfigurationRef<T>?) : ConfigurationPreferenceResult<T>
}

class FrozenConfigurationSnapshot(
    val ref: ConfigurationRef<*>,
    bytes: ByteArray,
) {
    private val contents = bytes.clone()
    val bytes: ByteArray get() = contents.clone()
}

fun interface ConfigurationBytesSink {
    fun write(bytes: ByteArray, offset: Int, length: Int)
}

sealed interface ConfigurationEncodingResult {
    data object Encoded : ConfigurationEncodingResult
    data class Rejected(val issues: List<ConfigurationIssue>) : ConfigurationEncodingResult
    data class Failed(val code: String, val message: String) : ConfigurationEncodingResult
}

interface ConfigurationStorage {
    suspend fun read(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot?
    fun stage(typeId: ConfigurationTypeId, previous: ConfigurationRef<*>?): ConfigurationStorageStage
    suspend fun remove(ref: ConfigurationRef<*>): Boolean
}

interface ConfigurationStorageStage : AutoCloseable {
    val sink: ConfigurationBytesSink
    suspend fun commit(publication: ConfigurationPublication): ConfigurationStorageResult
}

data class ConfigurationPublication(
    val previous: ConfigurationRef<*>?,
    val displayName: String,
    val target: TargetFingerprint?,
    val state: ConfigurationRecordState,
    val origin: ConfigurationOrigin,
    val available: Boolean,
    val verification: ConfigurationVerification,
    val repositoryMetadata: ByteArray?,
)

sealed interface ConfigurationStorageResult {
    data class Published(val ref: ConfigurationRef<*>) : ConfigurationStorageResult
    data class Conflict(val current: ConfigurationRef<*>?) : ConfigurationStorageResult
    data class Failed(val code: String) : ConfigurationStorageResult
}

interface ConfigurationRepositoryContext {
    val identity: ExactExtensionRef
    val plugin: PluginContext
    val storage: ConfigurationStorage
    val artifacts: ArtifactManager
    val nowEpochMillis: Long
}

interface ConfigurationRunDecodeContext {
    val identity: ExactExtensionRef
    val plugin: PluginContext
    fun snapshot(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot?
}

interface ConfigurationRepositoryFactory<T : ConfigurationDocument> {
    val typeId: ConfigurationTypeId
    val documentClass: KClass<T>
    fun createRepository(context: ConfigurationRepositoryContext): ConfigurationRepository<T>
    fun createRunDecoder(context: ConfigurationRunDecodeContext): ConfigurationRunDecoder<T>
}

interface ConfigurationRepository<T : ConfigurationDocument> : AutoCloseable {
    val typeId: ConfigurationTypeId
    val documentClass: KClass<T>
    fun observe(query: ConfigurationQuery = ConfigurationQuery.All): Flow<List<ConfigurationRecord<T>>>
    suspend fun read(ref: ConfigurationRef<T>): T
    suspend fun create(
        request: ConfigurationCreate<T>,
        attribution: HostConfigurationAttribution,
    ): ConfigurationCommitResult<T>
    suspend fun update(
        request: ConfigurationUpdate<T>,
        attribution: HostConfigurationAttribution,
    ): ConfigurationCommitResult<T>
    /**
     * Forks a new Host-owned record using the provenance chosen by the Host for this call.
     * The repository SHALL publish that attribution origin with the staged bytes and metadata.
     */
    suspend fun fork(
        ref: ConfigurationRef<T>,
        attribution: HostConfigurationAttribution,
    ): ConfigurationCommitResult<T>
    suspend fun delete(ref: ConfigurationRef<T>): ConfigurationDeleteResult
    suspend fun import(
        source: ConfigurationImportSource,
        attribution: HostConfigurationAttribution,
    ): ConfigurationImportResult<T>
    suspend fun export(ref: ConfigurationRef<T>, sink: ConfigurationExportSink): ConfigurationExportResult
    suspend fun resolve(request: ConfigurationSelectionRequest): ConfigurationSelectionResult<T>
    suspend fun setPreferred(request: ConfigurationPreferenceUpdate<T>): ConfigurationPreferenceResult<T>
    fun decode(snapshot: FrozenConfigurationSnapshot): T
    fun encode(document: T, sink: ConfigurationBytesSink): ConfigurationEncodingResult
}

interface ConfigurationRunDecoder<T : ConfigurationDocument> : AutoCloseable {
    val typeId: ConfigurationTypeId
    val documentClass: KClass<T>
    fun decode(snapshot: FrozenConfigurationSnapshot): T
}
