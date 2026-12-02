package com.ghostlock.plugin.api.v2

import java.util.Collections
import java.util.LinkedHashSet

class OperationDescriptor(
    val ref: OperationRef,
    val displayNameKey: String,
    val requestType: OperationType,
    val successValueType: OperationType,
    domains: Set<ExecutionDomain>,
    requestSlots: List<RequestSlotDescriptor> = emptyList(),
) {
    val domains: Set<ExecutionDomain> = Collections.unmodifiableSet(LinkedHashSet(domains))
    val requestSlots: List<RequestSlotDescriptor> = java.util.List.copyOf(requestSlots)

    init {
        ApiValidation.manifestId(displayNameKey, "displayNameKey")
        require(this.domains.isNotEmpty()) { "domains must not be empty" }
        this.domains.forEach { java.util.Objects.requireNonNull(it, "domains must not contain null") }
        require(this.requestSlots.map { it.id }.toSet().size == this.requestSlots.size) {
            "request slot ids must be unique"
        }
    }

    operator fun component1(): OperationRef = ref

    operator fun component2(): String = displayNameKey

    operator fun component3(): OperationType = requestType

    operator fun component4(): OperationType = successValueType

    operator fun component5(): Set<ExecutionDomain> = domains

    operator fun component6(): List<RequestSlotDescriptor> = requestSlots

    fun copy(
        ref: OperationRef = this.ref,
        displayNameKey: String = this.displayNameKey,
        requestType: OperationType = this.requestType,
        successValueType: OperationType = this.successValueType,
        domains: Set<ExecutionDomain> = this.domains,
        requestSlots: List<RequestSlotDescriptor> = this.requestSlots,
    ): OperationDescriptor = OperationDescriptor(
        ref,
        displayNameKey,
        requestType,
        successValueType,
        domains,
        requestSlots,
    )

    override fun equals(other: Any?): Boolean = other is OperationDescriptor &&
        ref == other.ref &&
        displayNameKey == other.displayNameKey &&
        requestType == other.requestType &&
        successValueType == other.successValueType &&
        domains == other.domains && requestSlots == other.requestSlots

    override fun hashCode(): Int = arrayOf(
        ref,
        displayNameKey,
        requestType,
        successValueType,
        domains,
        requestSlots,
    ).contentHashCode()

    override fun toString(): String =
        "OperationDescriptor(ref=$ref, displayNameKey=$displayNameKey, requestType=$requestType, " +
            "successValueType=$successValueType, domains=$domains)"
}

class RequestSlotDescriptor(
    val id: String,
    val required: Boolean,
    val type: OperationType,
    val artifactKind: String = "",
) {
    init {
        ApiValidation.manifestId(id, "request slot id")
        require(type is OperationType.ConfigurationRefType || type is OperationType.ArtifactRefType) {
            "request slots must reference a configuration or artifact"
        }
        if (type is OperationType.ArtifactRefType) ApiValidation.manifestId(artifactKind, "artifactKind")
        else require(artifactKind.isEmpty()) { "configuration request slots must not declare artifactKind" }
        if (required) require(!type.nullable) { "required request slots must not be nullable" }
    }

    override fun equals(other: Any?): Boolean = other is RequestSlotDescriptor && id == other.id &&
        required == other.required && type == other.type && artifactKind == other.artifactKind
    override fun hashCode(): Int = arrayOf(id, required, type, artifactKind).contentHashCode()
}

class OperationSurfaceDescriptor(
    val id: OperationSurfaceId,
    val displayNameKey: String,
    val serviceInterface: String,
    operations: List<OperationDescriptor>,
) {
    val operations: List<OperationDescriptor> = java.util.List.copyOf(operations)

    init {
        ApiValidation.manifestId(displayNameKey, "displayNameKey")
        ApiValidation.jvmClassName(serviceInterface, "serviceInterface")
        require(this.operations.isNotEmpty()) { "operations must not be empty" }
        require(this.operations.all { it.ref.surfaceId == id }) {
            "every operation must belong to this surface"
        }
        require(this.operations.map { it.ref.operationId }.toSet().size == this.operations.size) {
            "operation ids must be unique within a surface"
        }
    }

    operator fun component1(): OperationSurfaceId = id

    operator fun component2(): String = displayNameKey

    operator fun component3(): String = serviceInterface

    operator fun component4(): List<OperationDescriptor> = operations

    fun copy(
        id: OperationSurfaceId = this.id,
        displayNameKey: String = this.displayNameKey,
        serviceInterface: String = this.serviceInterface,
        operations: List<OperationDescriptor> = this.operations,
    ): OperationSurfaceDescriptor = OperationSurfaceDescriptor(
        id,
        displayNameKey,
        serviceInterface,
        operations,
    )

    override fun equals(other: Any?): Boolean = other is OperationSurfaceDescriptor &&
        id == other.id &&
        displayNameKey == other.displayNameKey &&
        serviceInterface == other.serviceInterface &&
        operations == other.operations

    override fun hashCode(): Int = arrayOf(
        id,
        displayNameKey,
        serviceInterface,
        operations,
    ).contentHashCode()

    override fun toString(): String =
        "OperationSurfaceDescriptor(id=$id, displayNameKey=$displayNameKey, " +
            "serviceInterface=$serviceInterface, operations=$operations)"
}

data class OperationCall(
    val ref: OperationRef,
    val request: OperationValue,
)

typealias OperationCallResult = OperationOutcome<OperationValue>

class EncodedOperationRequest(
    val operation: OperationRef,
    val value: OperationValue,
    configurationRefs: List<ConfigurationRef<*>>,
    artifactRefs: List<ArtifactRef>,
) {
    val configurationRefs: List<ConfigurationRef<*>> = java.util.List.copyOf(configurationRefs)
    val artifactRefs: List<ArtifactRef> = java.util.List.copyOf(artifactRefs)
}

interface OperationRequestEncoder {
    val descriptor: OperationSurfaceDescriptor

    fun encode(operation: OperationRef, request: Any): EncodedOperationRequest

    fun client(operation: OperationRef): OperationClient<*, *>? = null

    fun requestBinder(operation: OperationRef): RootRequestBinder<*>? = null
}

interface OperationDispatcher {
    val descriptor: OperationSurfaceDescriptor

    suspend fun invoke(call: OperationCall): OperationCallResult
}

interface OperationRegistry {
    fun surfaces(): List<OperationSurfaceDescriptor>

    suspend fun invoke(call: OperationCall): OperationCallResult

    fun facts(): List<OperationFact>
}
