package com.ghostlock.plugin.api.v2

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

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
    val revision: Long,
) {
    init {
        ApiValidation.sha256(payloadDigest)
        require(revision > 0) { "revision must be positive" }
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

sealed interface ConfigurationOrigin {
    data class Package(val resource: PluginResourceRef) : ConfigurationOrigin
    data class UserImport(val importer: ExactExtensionRef?) : ConfigurationOrigin
    data class Provider(val source: ExactExtensionRef) : ConfigurationOrigin
    data class UserFork(val source: ConfigurationRecordId) : ConfigurationOrigin
    data class UserCreated(val owner: ExactExtensionRef?) : ConfigurationOrigin
}

data class ConfigurationRecord<T : Any>(
    val ref: ConfigurationRef<T>,
    val origin: ConfigurationOrigin,
    val displayName: String,
    val available: Boolean,
    val state: ConfigurationRecordState = ConfigurationRecordState.READY,
    val target: TargetFingerprint? = null,
    val verification: ConfigurationVerification = ConfigurationVerification.UNVERIFIED,
    val preferred: Boolean = false,
    val lastSuccessfulAtEpochMillis: Long? = null,
) {
    init {
        ApiValidation.text(displayName, "displayName")
    }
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

    suspend fun ingest(
        kind: String,
        displayName: String,
        mediaType: String,
        payload: ReadablePayload,
    ): ArtifactIngestResult

    suspend fun open(ref: ArtifactRef): ArtifactReader

    suspend fun export(ref: ArtifactRef): Boolean

    suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot

    suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult
}

sealed interface ArtifactIngestResult {
    data class Committed(val ref: ArtifactRef) : ArtifactIngestResult
    data class Failed(val code: String) : ArtifactIngestResult
}

interface RunArtifact {
    val ref: ArtifactRef
    val verifiedPath: String
}

enum class FrozenRefStatus {
    MATCH,
    MISSING,
    TYPE_MISMATCH,
    REVISION_MISMATCH,
    DIGEST_MISMATCH,
}

interface RunResources {
    val executionDomain: ExecutionDomain

    fun checkConfiguration(
        ref: ConfigurationRef<*>,
        expectedValueType: PluginTypeId,
    ): FrozenRefStatus

    fun checkArtifact(ref: ArtifactRef): FrozenRefStatus

    /** Returns the predecoded document bound to this frozen run reference. */
    fun <T : ConfigurationDocument> configuration(ref: ConfigurationRef<T>): T

    fun artifact(ref: ArtifactRef): RunArtifact
}

interface RunSessionStopHandler {
    fun requestStop()
}
