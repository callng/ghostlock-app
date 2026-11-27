package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.api.v2.ExternalEffectState
import com.ghostlock.plugin.api.v2.OperationCall
import com.ghostlock.plugin.api.v2.OperationCallResult
import com.ghostlock.plugin.api.v2.OperationDispatcher
import com.ghostlock.plugin.api.v2.OperationFact
import com.ghostlock.plugin.api.v2.OperationInvocationId
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.OperationRegistry
import com.ghostlock.plugin.api.v2.OperationSurfaceDescriptor
import com.ghostlock.plugin.api.v2.OperationTerminal
import java.util.concurrent.CancellationException

/** Contract fixture only; production RUN_SESSION ownership remains a Host responsibility. */
class FakeRunSessionRegistry(
    dispatchers: List<OperationDispatcher>,
    acquiredOwners: List<LifecycleProbe> = emptyList(),
) : OperationRegistry, AutoCloseable {
    private val lock = Any()
    private val dispatchers = java.util.List.copyOf(dispatchers)
    private val acquiredOwners = java.util.List.copyOf(acquiredOwners)
    private val dispatchersBySurface = this.dispatchers.associateBy { it.descriptor.id }
    private val mutableFacts = ArrayList<OperationFact>()
    private var nextInvocationSequence = 1L
    private var activeInvocations = 0
    private var closed = false

    var cleanupResult: LifecycleCleanupResult? = null
        private set

    init {
        require(dispatchersBySurface.size == this.dispatchers.size) {
            "fake registry contains duplicate operation surfaces"
        }
        require(this.acquiredOwners.toSet().size == this.acquiredOwners.size) {
            "fake registry contains the same lifecycle owner more than once"
        }
    }

    override fun surfaces(): List<OperationSurfaceDescriptor> =
        java.util.List.copyOf(dispatchers.map(OperationDispatcher::descriptor))

    override suspend fun invoke(call: OperationCall): OperationCallResult {
        val invocationId = synchronized(lock) {
            check(!closed) { "fake registry is closed" }
            activeInvocations++
            OperationInvocationId(nextInvocationSequence++)
        }
        val outcome = try {
            val dispatcher = dispatchersBySurface[call.ref.surfaceId]
            if (dispatcher == null || dispatcher.descriptor.operations.none { it.ref == call.ref }) {
                OperationOutcome.Refused("operation.not-found", "operation is not registered")
            } else {
                try {
                    dispatcher.invoke(call)
                } catch (_: CancellationException) {
                    OperationOutcome.Cancelled(ExternalEffectState.UNKNOWN)
                } catch (_: Exception) {
                    OperationOutcome.Unknown(
                        "operation.failure",
                        "operation invocation failed",
                        ExternalEffectState.UNKNOWN,
                    )
                }
            }
        } catch (error: Error) {
            synchronized(lock) { activeInvocations-- }
            throw error
        }
        synchronized(lock) {
            mutableFacts += outcome.toFact(invocationId, call.ref)
            activeInvocations--
        }
        return outcome
    }

    override fun facts(): List<OperationFact> = synchronized(lock) {
        java.util.List.copyOf(mutableFacts)
    }

    override fun close() {
        val owners = synchronized(lock) {
            if (closed) return
            check(activeInvocations == 0) { "fake registry cannot close with live invocations" }
            closed = true
            acquiredOwners
        }
        cleanupResult = LifecycleFixtures.closeInReverse(owners)
    }
}

private fun OperationCallResult.toFact(
    invocationId: OperationInvocationId,
    ref: OperationRef,
): OperationFact = when (this) {
    is OperationOutcome.Completed -> OperationFact(
        invocationId,
        ref,
        OperationTerminal.COMPLETED,
        effect,
        null,
    )
    is OperationOutcome.Refused -> OperationFact(
        invocationId,
        ref,
        OperationTerminal.REFUSED,
        ExternalEffectState.NONE,
        code,
    )
    is OperationOutcome.Failed -> OperationFact(
        invocationId,
        ref,
        OperationTerminal.FAILED,
        effect,
        code,
    )
    is OperationOutcome.Cancelled -> OperationFact(
        invocationId,
        ref,
        OperationTerminal.CANCELLED,
        effect,
        null,
    )
    is OperationOutcome.Unknown -> OperationFact(
        invocationId,
        ref,
        OperationTerminal.UNKNOWN,
        effect,
        code,
    )
}
