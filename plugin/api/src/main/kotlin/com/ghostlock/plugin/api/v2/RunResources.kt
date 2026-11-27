package com.ghostlock.plugin.api.v2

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
