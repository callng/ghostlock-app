package com.ghostlock.plugin.api.v2

import kotlinx.coroutines.flow.Flow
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

data class ConfigurationSnapshot(
    val ref: ConfigurationRef<*>,
    val mediaType: String,
    val jsonBytes: ByteArray,
) {
    init {
        ApiValidation.stableCode(mediaType, "mediaType")
    }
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

    suspend fun <T : Any> load(ref: ConfigurationRef<T>): T

    suspend fun <T : Any> save(
        type: ConfigurationType<T>,
        value: T,
        origin: ConfigurationOrigin,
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
    val available: Boolean,
)

interface ArtifactReader : AutoCloseable {
    val size: Long

    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

interface ReadablePayload {
    fun open(): ArtifactReader
}

data class ArtifactSnapshot(
    val ref: ArtifactRef,
    val mediaType: String,
    val size: Long,
    val digest: String,
    val source: ReadablePayload,
) {
    init {
        ApiValidation.stableCode(mediaType, "mediaType")
        require(size >= 0) { "size must not be negative" }
        ApiValidation.sha256(digest)
        require(digest == ref.digest) { "snapshot digest must match artifact ref" }
    }
}

interface ArtifactManager {
    suspend fun import(kind: String): ArtifactRef?

    suspend fun open(ref: ArtifactRef): ArtifactReader

    suspend fun export(ref: ArtifactRef): Boolean

    suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot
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
