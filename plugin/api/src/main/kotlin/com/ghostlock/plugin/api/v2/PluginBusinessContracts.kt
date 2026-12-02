package com.ghostlock.plugin.api.v2

import kotlin.reflect.KClass

/** Marker implemented by durable, plugin-owned structured configuration types. */
interface ConfigurationDocument

/** Marker implemented by Consumer-owned execution options. */
interface ConsumerOptions

@JvmInline
value class RequestSlotId(val value: String) {
    init {
        ApiValidation.manifestId(value, "request slot id")
    }
}

sealed interface SelectedSourceInput {
    data class Configuration(val ref: ConfigurationRef<*>) : SelectedSourceInput
    data class Artifact(val ref: ArtifactRef) : SelectedSourceInput
}

data class TargetFingerprint(val scheme: String, val value: String) {
    init {
        ApiValidation.stableCode(scheme, "scheme")
        ApiValidation.stableCode(value, "value")
    }
}

data class SourceOpenInput(
    val slot: RequestSlotDescriptor,
    val target: TargetFingerprint?,
)

interface SourceContext {
    val identity: ExactExtensionRef
    val plugin: PluginContext
    val executor: OperationExecutor
}

interface ConfigurationSourceFactory<T : Any> {
    val outputClass: KClass<T>
    fun open(input: SourceOpenInput, context: SourceContext): ConfigurationSource<T>
}

interface ConfigurationSource<T : Any> : AutoCloseable {
    suspend fun produce(): SourceResult<T>
}

data class SourceArtifact(
    val kind: String,
    val mediaType: String,
    val displayName: String,
    val payload: ReadablePayload,
)

sealed interface SourceResult<out T : Any> {
    data class Complete<T : Any>(val value: T, val issues: List<ConfigurationIssue>) : SourceResult<T>
    data class Partial<T : Any>(val value: T?, val issues: List<ConfigurationIssue>) : SourceResult<T>
    data class Failed(val code: String, val message: String) : SourceResult<Nothing>
    data object Cancelled : SourceResult<Nothing>
}

interface ConsumerInputAssembler<Q : Any> {
    fun build(sources: Map<RequestSlotId, SelectedSourceInput>, options: ConsumerOptions): Q
}

interface OperationClient<Q : Any, R : Any> {
    val ref: OperationRef
    fun encode(request: Q): EncodedOperationRequest
    fun decode(result: OperationCallResult): OperationOutcome<R>
}

interface OperationExecutor {
    suspend fun <Q : Any, R : Any> execute(
        client: OperationClient<Q, R>,
        request: Q,
        executionDomain: ExecutionDomain,
    ): OperationOutcome<R>
}

interface RootRequestBinder<Q : Any> {
    fun encode(request: Q): EncodedOperationRequest
    fun hydrate(request: Q, resources: RunResources): Q
}
