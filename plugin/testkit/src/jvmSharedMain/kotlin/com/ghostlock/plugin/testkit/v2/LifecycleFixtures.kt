package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.api.v2.PluginException
import com.ghostlock.plugin.api.v2.PluginFailureCode
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

enum class LifecycleEventKind {
    ACQUIRED,
    CLOSED,
    CLOSE_FAILED,
}

data class LifecycleEvent(
    val sequence: Long,
    val owner: String,
    val kind: LifecycleEventKind,
)

class LifecycleTrace {
    private val mutableEvents = ArrayList<LifecycleEvent>()
    private var nextSequence = 0L

    val events: List<LifecycleEvent>
        @Synchronized get() = Collections.unmodifiableList(ArrayList(mutableEvents))

    @Synchronized
    internal fun record(owner: String, kind: LifecycleEventKind) {
        require(owner.isNotBlank()) { "owner must not be blank" }
        mutableEvents += LifecycleEvent(nextSequence++, owner, kind)
    }

    fun closedOwners(): List<String> = events.filter { it.kind == LifecycleEventKind.CLOSED }.map { it.owner }

    fun failedOwners(): List<String> = events.filter { it.kind == LifecycleEventKind.CLOSE_FAILED }.map { it.owner }
}

/** Strict owner-call spy: a second close is test misuse, not the idempotent lifecycle model below. */
class LifecycleProbe(
    val owner: String,
    private val trace: LifecycleTrace,
    private val closeFailure: Exception? = null,
) : AutoCloseable {
    var closeCount: Int = 0
        private set

    init {
        trace.record(owner, LifecycleEventKind.ACQUIRED)
    }

    override fun close() {
        closeCount++
        check(closeCount == 1) { "$owner closed more than once" }
        closeFailure?.let {
            trace.record(owner, LifecycleEventKind.CLOSE_FAILED)
            throw it
        }
        trace.record(owner, LifecycleEventKind.CLOSED)
    }
}

data class LifecycleCleanupFailure(
    val owner: String,
    val error: Exception,
)

class LifecycleCleanupResult internal constructor(failures: List<LifecycleCleanupFailure>) {
    val failures: List<LifecycleCleanupFailure> = Collections.unmodifiableList(ArrayList(failures))
    val succeeded: Boolean get() = failures.isEmpty()
}

object LifecycleFixtures {
    fun closeInReverse(acquired: List<LifecycleProbe>): LifecycleCleanupResult {
        val snapshot = ArrayList(acquired)
        require(snapshot.toSet().size == snapshot.size) { "acquired contains the same probe more than once" }
        val failures = ArrayList<LifecycleCleanupFailure>()
        snapshot.asReversed().forEach { probe ->
            try {
                probe.close()
            } catch (error: Exception) {
                failures += LifecycleCleanupFailure(probe.owner, error)
            }
        }
        return LifecycleCleanupResult(failures)
    }

    fun requireClosedExactlyOnceInReverse(acquired: List<LifecycleProbe>, trace: LifecycleTrace) {
        val expected = acquired.asReversed().filter { it.closeCount == 1 }.map { it.owner }
        val observed = trace.events
            .filter { it.kind == LifecycleEventKind.CLOSED || it.kind == LifecycleEventKind.CLOSE_FAILED }
            .map { it.owner }
        check(observed == expected) { "close order mismatch: expected=$expected observed=$observed" }
        check(acquired.all { it.closeCount == 1 }) { "a lifecycle probe was not closed exactly once" }
    }
}

enum class OneShotLifecycleState {
    CREATED,
    EXECUTING,
    STOP_REQUESTED,
    TERMINAL,
    CLOSED,
}

class OneShotLifecycleFixture(
    private val failFirstClose: Boolean = false,
) : AutoCloseable {
    private val stopRequested = AtomicBoolean(false)
    private var executeClaimed = false
    private var firstClose = true

    @Volatile
    var state: OneShotLifecycleState = OneShotLifecycleState.CREATED
        private set

    @Volatile
    var stopSignalCount: Int = 0
        private set

    fun execute(block: (cancellationRequested: () -> Boolean) -> Unit) {
        synchronized(this) {
            if (executeClaimed || state != OneShotLifecycleState.CREATED) {
                throw PluginException(PluginFailureCode.CONTRACT_FAILURE, "one-shot execution already claimed")
            }
            executeClaimed = true
            state = OneShotLifecycleState.EXECUTING
        }
        try {
            block(stopRequested::get)
        } finally {
            synchronized(this) {
                if (state == OneShotLifecycleState.EXECUTING || state == OneShotLifecycleState.STOP_REQUESTED) {
                    state = OneShotLifecycleState.TERMINAL
                }
            }
        }
    }

    @Synchronized
    fun requestStop() {
        if (state == OneShotLifecycleState.TERMINAL || state == OneShotLifecycleState.CLOSED) return
        if (!stopRequested.compareAndSet(false, true)) return
        run {
            stopSignalCount++
            state = when (state) {
                OneShotLifecycleState.CREATED -> OneShotLifecycleState.TERMINAL
                OneShotLifecycleState.EXECUTING -> OneShotLifecycleState.STOP_REQUESTED
                else -> state
            }
        }
    }

    @Synchronized
    override fun close() {
        if (state == OneShotLifecycleState.CLOSED) return
        if (state == OneShotLifecycleState.EXECUTING || state == OneShotLifecycleState.STOP_REQUESTED) {
            throw PluginException(PluginFailureCode.CONTRACT_FAILURE, "close cannot run during live execution")
        }
        state = OneShotLifecycleState.CLOSED
        if (firstClose && failFirstClose) {
            firstClose = false
            throw PluginException(PluginFailureCode.CLEANUP_FAILURE, "fixture close failure")
        }
        firstClose = false
    }
}
