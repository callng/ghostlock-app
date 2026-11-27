package dev.ghostlock.h2fixture

import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginStateComponent
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.OperationCall
import com.ghostlock.plugin.api.v2.OperationCallResult
import com.ghostlock.plugin.api.v2.OperationDescriptor
import com.ghostlock.plugin.api.v2.OperationDispatcher
import com.ghostlock.plugin.api.v2.OperationId
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.OperationSurfaceDescriptor
import com.ghostlock.plugin.api.v2.OperationSurfaceId
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.PluginTypeId
import com.ghostlock.plugin.api.v2.RunResources
import com.ghostlock.plugin.api.v2.StateIssue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

interface OwnerContract {
    fun value(): String
}

interface OwnerPoint {
    fun source(): String
}

@Serializable
data class ProviderBean(val label: String)

interface ScopedService {
    fun identity(): Int
}

interface HostScopedService : ScopedService
interface PluginScopedService : ScopedService
interface PreparationScopedService : ScopedService
interface RunScopedService : ScopedService

object RuntimeEvents {
    val events = CopyOnWriteArrayList<String>()
    val nextIdentity = AtomicInteger()
    var failExtensionClose = false
    var failServiceClose = false
    var blockServiceConstruction = false
    private var serviceConstructionStarted = CountDownLatch(1)
    private var releaseServiceConstruction = CountDownLatch(1)

    fun resetServiceConstructionBarrier() {
        serviceConstructionStarted = CountDownLatch(1)
        releaseServiceConstruction = CountDownLatch(1)
        blockServiceConstruction = true
    }

    fun awaitServiceConstruction(): Boolean = serviceConstructionStarted.await(5, TimeUnit.SECONDS)

    fun releaseServiceConstruction() {
        releaseServiceConstruction.countDown()
    }

    fun blockIfRequested() {
        if (!blockServiceConstruction) return
        serviceConstructionStarted.countDown()
        check(releaseServiceConstruction.await(5, TimeUnit.SECONDS)) { "service construction release timed out" }
        blockServiceConstruction = false
    }
}

class ConsumerA(@Suppress("UNUSED_PARAMETER") context: PluginContext) : OwnerPoint, AutoCloseable {
    override fun source(): String = "a"

    override fun close() {
        RuntimeEvents.events += "extension-a"
        if (RuntimeEvents.failExtensionClose) error("extension close failure")
    }
}

class ConsumerB(@Suppress("UNUSED_PARAMETER") context: PluginContext) : OwnerPoint, AutoCloseable {
    override fun source(): String = "b"

    override fun close() {
        RuntimeEvents.events += "extension-b"
    }
}

class ScopedServiceImpl(@Suppress("UNUSED_PARAMETER") context: PluginContext) : ScopedService, AutoCloseable {
    init {
        RuntimeEvents.blockIfRequested()
    }
    private val id = RuntimeEvents.nextIdentity.incrementAndGet()

    override fun identity(): Int = id

    override fun close() {
        RuntimeEvents.events += "service-$id"
        if (RuntimeEvents.failServiceClose) error("service close failure")
    }
}

class HostScopedServiceImpl(context: PluginContext) : HostScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

class PluginScopedServiceImpl(context: PluginContext) : PluginScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

class PreparationScopedServiceImpl(context: PluginContext) : PreparationScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

class RunScopedServiceImpl(context: PluginContext) : RunScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

@Serializable
data class AttackRequest(val address: ULong)

@Serializable
data class AttackResult(val changed: Boolean)

interface AttackOperations {
    suspend fun attack(request: AttackRequest): OperationOutcome<AttackResult>
}

class AttackService(@Suppress("UNUSED_PARAMETER") context: PluginContext) : AttackOperations {
    override suspend fun attack(request: AttackRequest): OperationOutcome<AttackResult> =
        OperationOutcome.Completed(AttackResult(request.address > 0u), com.ghostlock.plugin.api.v2.ExternalEffectState.APPLIED)
}

class OptionalAttackService(@Suppress("UNUSED_PARAMETER") context: PluginContext) : AttackOperations {
    override suspend fun attack(request: AttackRequest): OperationOutcome<AttackResult> =
        OperationOutcome.Completed(AttackResult(false), com.ghostlock.plugin.api.v2.ExternalEffectState.NONE)
}

class BadDispatcher : OperationDispatcher {
    override val descriptor: OperationSurfaceDescriptor
        get() = error("bad dispatcher must be rejected before construction")

    override suspend fun invoke(call: OperationCall): OperationCallResult =
        error("bad dispatcher must not be invoked")
}

class AttackDispatcher(
    @Suppress("UNUSED_PARAMETER") resources: RunResources,
    @Suppress("UNUSED_PARAMETER") serviceProvider: () -> AttackOperations,
) : OperationDispatcher {
    override val descriptor = DESCRIPTOR

    override suspend fun invoke(call: OperationCall): OperationCallResult =
        OperationOutcome.Refused("fixture.not-invoked", "fixture dispatcher is admission-only")

    companion object {
        private val SURFACE = OperationSurfaceId("dev.ghostlock.h2fixture", "attack")
        private val DESCRIPTOR = OperationSurfaceDescriptor(
            id = SURFACE,
            displayNameKey = "surface.attack",
            serviceInterface = "dev.ghostlock.h2fixture.AttackOperations",
            operations = listOf(
                OperationDescriptor(
                    ref = OperationRef(SURFACE, OperationId("run")),
                    displayNameKey = "operation.run",
                    requestType = OperationType.PluginDto(
                        PluginTypeId("dev.ghostlock.h2fixture", "main", "dev.ghostlock.h2fixture.AttackRequest"),
                        nullable = false,
                    ),
                    successValueType = OperationType.PluginDto(
                        PluginTypeId("dev.ghostlock.h2fixture", "main", "dev.ghostlock.h2fixture.AttackResult"),
                        nullable = false,
                    ),
                    domains = setOf(ExecutionDomain.DESKTOP_CHILD),
                ),
            ),
        )
    }
}

@Serializable
data class Settings(val attempts: Int)

class SettingsComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<Settings>,
    AutoCloseable {
    private val mutable = MutableStateFlow(Settings(3))
    override val state: StateFlow<Settings> = mutable

    override fun getState(): Settings = mutable.value

    override fun validate(state: Settings): List<StateIssue> =
        if (state.attempts > 0) emptyList() else listOf(StateIssue("attempts.invalid", "attempts must be positive"))

    override fun loadState(state: Settings) {
        mutable.value = state
    }

    fun update(attempts: Int) {
        mutable.value = Settings(attempts)
    }

    override fun close() {
        RuntimeEvents.events += "state"
    }
}

class InvalidDefaultComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<Settings>, AutoCloseable {
    private val mutable = MutableStateFlow(Settings(0))
    override val state: StateFlow<Settings> = mutable
    override fun getState(): Settings = mutable.value
    override fun validate(state: Settings): List<StateIssue> =
        if (state.attempts > 0) emptyList() else listOf(StateIssue("attempts.invalid", "attempts must be positive"))
    override fun loadState(state: Settings) {
        mutable.value = state
    }
    override fun close() {
        RuntimeEvents.events += "state-invalid-default"
    }
}

data class PlainState(val value: Int)

class MissingSerializerComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<PlainState> {
    private val mutable = MutableStateFlow(PlainState(1))
    override val state: StateFlow<PlainState> = mutable
    override fun getState(): PlainState = mutable.value
    override fun validate(state: PlainState): List<StateIssue> = emptyList()
    override fun loadState(state: PlainState) {
        mutable.value = state
    }
}

class ThrowingLoadComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<Settings>, AutoCloseable {
    private val mutable = MutableStateFlow(Settings(5))
    override val state: StateFlow<Settings> = mutable
    override fun getState(): Settings = mutable.value
    override fun validate(state: Settings): List<StateIssue> = emptyList()
    override fun loadState(state: Settings) {
        error("load failure")
    }
    override fun close() {
        RuntimeEvents.events += "state-throwing-load"
    }
}

class ThrowingExtension(@Suppress("UNUSED_PARAMETER") context: PluginContext) : OwnerPoint {
    init {
        RuntimeEvents.events += "throwing-extension-constructor"
        error("extension constructor failure")
    }
    override fun source(): String = error("unreachable")
}

class IsolatedClass
