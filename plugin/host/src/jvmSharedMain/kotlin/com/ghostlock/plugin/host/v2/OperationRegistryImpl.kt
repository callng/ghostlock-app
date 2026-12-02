package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.ExternalEffectState
import com.ghostlock.plugin.api.v2.OperationCall
import com.ghostlock.plugin.api.v2.OperationCallResult
import com.ghostlock.plugin.api.v2.OperationDispatcher
import com.ghostlock.plugin.api.v2.OperationFact
import com.ghostlock.plugin.api.v2.RunResources
import com.ghostlock.plugin.api.v2.OperationInvocationId
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.OperationRegistry
import com.ghostlock.plugin.api.v2.OperationSurfaceDescriptor
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.OperationValue
import com.ghostlock.plugin.api.v2.OperationTerminal
import com.ghostlock.plugin.api.v2.ServiceKey
import java.lang.reflect.InvocationTargetException
import java.util.Collections
import kotlinx.coroutines.CancellationException

class OperationRegistryImpl internal constructor(
    private val admission: OperationRuntimeAdmission,
    private val scope: ScopedServiceContainer,
    private val resources: RunResources,
) : OperationRegistry, AutoCloseable {
    private val dispatchers = LinkedHashMap<com.ghostlock.plugin.api.v2.OperationSurfaceId, OperationDispatcher>()
    private val recordedFacts = ArrayList<OperationFact>()
    private var nextInvocation = 1L
    private var accepting = true
    private var closed = false

    override fun surfaces(): List<OperationSurfaceDescriptor> = admission.surfaces

    override suspend fun invoke(call: OperationCall): OperationCallResult {
        val invocation = synchronized(this) {
            check(accepting && !closed) { "operation registry is not accepting invocations" }
            val runtime = admission.runtimeOrNull(call.ref.surfaceId) ?: return OperationOutcome.Refused(
                "operation.surface.not-admitted",
                "operation surface is not admitted",
            )
            val descriptor = runtime.descriptor.operations.singleOrNull { it.ref == call.ref }
                ?: return OperationOutcome.Refused(
                    "operation.not-admitted",
                    "operation is not admitted",
                )
            if (resources.executionDomain !in descriptor.domains) {
                return OperationOutcome.Refused(
                    "operation.domain.mismatch",
                    "operation is unavailable in this execution domain",
                )
            }
            val dispatcher = dispatchers.getOrPut(call.ref.surfaceId) { construct(runtime) }
            PendingInvocation(OperationInvocationId(nextInvocation++), dispatcher, descriptor.successValueType)
        }
        val outcome = try {
            invocation.dispatcher.invoke(call)
        } catch (_: CancellationException) {
            OperationOutcome.Unknown(
                "operation.cancelled-uncertain",
                "operation cancellation escaped the generated dispatcher",
                ExternalEffectState.UNKNOWN,
            )
        } catch (_: Throwable) {
            OperationOutcome.Unknown(
                "operation.runtime-failure",
                "operation invocation escaped the generated dispatcher",
                ExternalEffectState.UNKNOWN,
            )
        }
        val validated = if (outcome is OperationOutcome.Completed &&
            !operationValueMatches(invocation.successValueType, outcome.value)
        ) {
            OperationOutcome.Unknown(
                "operation.result.invalid",
                "operation result differs from the admitted success type",
                ExternalEffectState.UNKNOWN,
            )
        } else {
            outcome
        }
        synchronized(this) {
            recordedFacts += validated.toFact(invocation.id, call.ref)
        }
        return validated
    }

    @Synchronized
    override fun facts(): List<OperationFact> = Collections.unmodifiableList(recordedFacts.toList())

    @Synchronized
    internal fun stopAccepting() {
        accepting = false
    }

    @Synchronized
    override fun close() {
        if (closed) return
        accepting = false
        closed = true
        val failures = ArrayList<Throwable>()
        dispatchers.values.toList().asReversed().forEach { dispatcher ->
            if (dispatcher is AutoCloseable) {
                try {
                    dispatcher.close()
                } catch (error: Throwable) {
                    failures += error
                }
            }
        }
        dispatchers.clear()
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("operation dispatcher cleanup failed", failures)
    }

    private fun construct(runtime: AdmittedOperationSurfaceRuntime): OperationDispatcher {
        @Suppress("UNCHECKED_CAST")
        val serviceType = runtime.serviceInterface as Class<Any>
        val provider = {
            scope.view(runtime.owner).service(ServiceKey(serviceType))
        }
        return try {
            runtime.dispatcherConstructor.newInstance(resources, provider) as OperationDispatcher
        } catch (error: Throwable) {
            throw (error as? InvocationTargetException)?.targetException ?: error
        }
    }
}

private data class PendingInvocation(
    val id: OperationInvocationId,
    val dispatcher: OperationDispatcher,
    val successValueType: OperationType,
)

internal fun operationValueMatches(type: OperationType, value: OperationValue): Boolean {
    if (value === OperationValue.Null) return type.nullable
    return when (type) {
        is OperationType.Builtin -> when (type.kind) {
            com.ghostlock.plugin.api.v2.BuiltinOperationType.UNIT ->
                value is OperationValue.ObjectValue && value.value.isEmpty()
            com.ghostlock.plugin.api.v2.BuiltinOperationType.BOOLEAN -> value is OperationValue.BooleanValue
            com.ghostlock.plugin.api.v2.BuiltinOperationType.INT8 ->
                (value as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()
                    ?.let { it in Byte.MIN_VALUE.toLong()..Byte.MAX_VALUE.toLong() } == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.INT16 ->
                (value as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()
                    ?.let { it in Short.MIN_VALUE.toLong()..Short.MAX_VALUE.toLong() } == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.INT32 ->
                (value as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()
                    ?.let { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() } == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.INT64 -> value is OperationValue.SignedIntegerValue
            com.ghostlock.plugin.api.v2.BuiltinOperationType.UINT8 ->
                (value as? OperationValue.UnsignedIntegerValue)?.canonicalDecimal?.toULongOrNull()
                    ?.let { it <= UByte.MAX_VALUE.toULong() } == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.UINT16 ->
                (value as? OperationValue.UnsignedIntegerValue)?.canonicalDecimal?.toULongOrNull()
                    ?.let { it <= UShort.MAX_VALUE.toULong() } == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.UINT32 ->
                (value as? OperationValue.UnsignedIntegerValue)?.canonicalDecimal?.toULongOrNull()
                    ?.let { it <= UInt.MAX_VALUE.toULong() } == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.UINT64 -> value is OperationValue.UnsignedIntegerValue
            com.ghostlock.plugin.api.v2.BuiltinOperationType.FLOAT32 ->
                (value as? OperationValue.DecimalValue)?.canonicalDecimal?.toFloatOrNull()?.isFinite() == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.FLOAT64 ->
                (value as? OperationValue.DecimalValue)?.canonicalDecimal?.toDoubleOrNull()?.isFinite() == true
            com.ghostlock.plugin.api.v2.BuiltinOperationType.DECIMAL -> value is OperationValue.DecimalValue
            com.ghostlock.plugin.api.v2.BuiltinOperationType.STRING -> value is OperationValue.StringValue
            com.ghostlock.plugin.api.v2.BuiltinOperationType.BYTES -> value is OperationValue.BytesValue
        }
        is OperationType.ListType -> value is OperationValue.ListValue &&
            value.value.all { operationValueMatches(type.element, it) }
        is OperationType.StringMapType -> value is OperationValue.ObjectValue &&
            value.value.values.all { operationValueMatches(type.value, it) }
        is OperationType.PluginDto -> value is OperationValue.ObjectValue
        is OperationType.ConfigurationRefType -> value.exactConfigurationRefObject()
        is OperationType.ArtifactRefType -> value.exactStringObject("id", "kind", "digest")
    }
}

private fun OperationValue.exactStringObject(vararg fields: String): Boolean =
    this is OperationValue.ObjectValue && value.keys == fields.toSet() &&
        value.values.all { it is OperationValue.StringValue }

private fun OperationValue.exactConfigurationRefObject(): Boolean {
    val fields = (this as? OperationValue.ObjectValue)?.value ?: return false
    return fields.keys == setOf("recordId", "ownerPluginId", "typeLocalId", "payloadDigest", "revision") &&
        fields.filterKeys { it != "revision" }.values.all { it is OperationValue.StringValue } &&
        (fields["revision"] as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()?.let { it > 0 } == true
}

private fun OperationCallResult.toFact(id: OperationInvocationId, ref: OperationRef): OperationFact = when (this) {
    is OperationOutcome.Completed -> OperationFact(id, ref, OperationTerminal.COMPLETED, effect, null)
    is OperationOutcome.Refused -> OperationFact(id, ref, OperationTerminal.REFUSED, ExternalEffectState.NONE, code)
    is OperationOutcome.Failed -> OperationFact(id, ref, OperationTerminal.FAILED, effect, code)
    is OperationOutcome.Cancelled -> OperationFact(id, ref, OperationTerminal.CANCELLED, effect, null)
    is OperationOutcome.Unknown -> OperationFact(id, ref, OperationTerminal.UNKNOWN, effect, code)
}
