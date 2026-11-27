package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.api.v2.BuiltinOperationType
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.ExternalEffectState
import com.ghostlock.plugin.api.v2.OperationCall
import com.ghostlock.plugin.api.v2.OperationCallResult
import com.ghostlock.plugin.api.v2.OperationDescriptor
import com.ghostlock.plugin.api.v2.OperationDispatcher
import com.ghostlock.plugin.api.v2.OperationId
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.OperationSurfaceDescriptor
import com.ghostlock.plugin.api.v2.OperationSurfaceId
import com.ghostlock.plugin.api.v2.OperationTerminal
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.OperationValue
import com.ghostlock.plugin.api.v2.PluginException
import com.ghostlock.plugin.api.v2.PluginFailureCode
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

class FakeRunSessionRegistryTest {
    @Test
    fun typedAndDynamicCallsReachTheSameServiceInstance() = runBlocking {
        val service = SharedService()
        val dispatcher = dispatcher { call ->
            val request = (call.request as OperationValue.StringValue).value
            when (val outcome = service.execute(request)) {
                is OperationOutcome.Completed -> OperationOutcome.Completed(
                    OperationValue.StringValue(outcome.value),
                    outcome.effect,
                )
                is OperationOutcome.Refused -> outcome
                is OperationOutcome.Failed -> outcome
                is OperationOutcome.Cancelled -> outcome
                is OperationOutcome.Unknown -> outcome
            }
        }
        val registry = FakeRunSessionRegistry(listOf(dispatcher))

        val typed = service.execute("typed")
        val dynamic = registry.invoke(call("dynamic"))

        assertEquals(OperationOutcome.Completed("result:typed", ExternalEffectState.APPLIED), typed)
        assertEquals(
            OperationOutcome.Completed(OperationValue.StringValue("result:dynamic"), ExternalEffectState.APPLIED),
            dynamic,
        )
        assertEquals(listOf("typed", "dynamic"), service.requests)
        assertEquals(1, registry.facts().single().invocationId.sequence)
        assertEquals(OperationTerminal.COMPLETED, registry.facts().single().terminal)
        assertEquals(ExternalEffectState.APPLIED, registry.facts().single().effect)
        assertEquals(null, registry.facts().single().reasonCode)
        assertNotSame(registry.surfaces(), registry.surfaces())
        assertNotSame(registry.facts(), registry.facts())
    }

    @Test
    fun everyTerminalCreatesTheExactHostOwnedFact() = runBlocking {
        val outcomes = listOf<OperationCallResult>(
            OperationOutcome.Completed(OperationValue.Null, ExternalEffectState.NONE),
            OperationOutcome.Refused("service.refused", "service refused"),
            OperationOutcome.Failed("service.failed", "service failed", ExternalEffectState.HELD),
            OperationOutcome.Cancelled(ExternalEffectState.UNKNOWN),
            OperationOutcome.Unknown("service.unknown", "service unknown", ExternalEffectState.UNKNOWN),
        )
        val terminals = listOf(
            OperationTerminal.COMPLETED,
            OperationTerminal.REFUSED,
            OperationTerminal.FAILED,
            OperationTerminal.CANCELLED,
            OperationTerminal.UNKNOWN,
        )
        val expectedReasons = listOf(null, "service.refused", "service.failed", null, "service.unknown")
        val index = AtomicInteger()
        val registry = FakeRunSessionRegistry(listOf(dispatcher { outcomes[index.getAndIncrement()] }))

        outcomes.indices.forEach { registry.invoke(call("request-$it")) }

        assertEquals((1L..5L).toList(), registry.facts().map { it.invocationId.sequence })
        assertEquals(terminals, registry.facts().map { it.terminal })
        assertEquals(outcomes.map(::effectOf), registry.facts().map { it.effect })
        assertEquals(expectedReasons, registry.facts().map { it.reasonCode })
    }

    @Test
    fun exactRefFailuresCancellationAndDispatcherFailureNeverRetry() = runBlocking {
        val calls = AtomicInteger()
        val registry = FakeRunSessionRegistry(listOf(dispatcher { call ->
            calls.incrementAndGet()
            when ((call.request as OperationValue.StringValue).value) {
                "cancel" -> throw CancellationException("stop")
                else -> throw IllegalStateException("hostile")
            }
        }))

        val missingSurface = registry.invoke(
            OperationCall(
                OperationRef(OperationSurfaceId("dev.other", "attack"), OperationId("run")),
                OperationValue.Null,
            ),
        )
        val missing = registry.invoke(
            OperationCall(
                OperationRef(SURFACE_ID, OperationId("missing")),
                OperationValue.Null,
            ),
        )
        val cancelled = registry.invoke(call("cancel"))
        val failed = registry.invoke(call("throw"))

        assertEquals(OperationOutcome.Refused("operation.not-found", "operation is not registered"), missingSurface)
        assertEquals(OperationOutcome.Refused("operation.not-found", "operation is not registered"), missing)
        assertEquals(OperationOutcome.Cancelled(ExternalEffectState.UNKNOWN), cancelled)
        assertEquals(
            OperationOutcome.Unknown("operation.failure", "operation invocation failed", ExternalEffectState.UNKNOWN),
            failed,
        )
        assertEquals(2, calls.get())
        assertEquals(
            listOf(
                OperationTerminal.REFUSED,
                OperationTerminal.REFUSED,
                OperationTerminal.CANCELLED,
                OperationTerminal.UNKNOWN,
            ),
            registry.facts().map { it.terminal },
        )
        assertEquals(listOf(1L, 2L, 3L, 4L), registry.facts().map { it.invocationId.sequence })
    }

    @Test
    fun concurrentCompletionOrderDoesNotChangeCallOrderInvocationIds() = runBlocking {
        val firstEntered = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        val registry = FakeRunSessionRegistry(listOf(dispatcher { call ->
            val request = (call.request as OperationValue.StringValue).value
            when (request) {
                "first" -> {
                    firstEntered.complete(Unit)
                    releaseFirst.await()
                }
                "second" -> {
                    secondEntered.complete(Unit)
                    releaseSecond.await()
                }
            }
            val effect = if (request == "first") ExternalEffectState.HELD else ExternalEffectState.NONE
            OperationOutcome.Completed(OperationValue.StringValue(request), effect)
        }))

        val first = async { registry.invoke(call("first")) }
        firstEntered.await()
        val second = async { registry.invoke(call("second")) }
        secondEntered.await()
        releaseSecond.complete(Unit)
        second.await()
        releaseFirst.complete(Unit)
        first.await()

        assertEquals(
            listOf(2L to ExternalEffectState.NONE, 1L to ExternalEffectState.HELD),
            registry.facts().map { it.invocationId.sequence to it.effect },
        )
    }

    @Test
    fun closeRejectsLiveInvocationThenClosesEveryOwnerOnceInReverse() = runBlocking {
        val trace = LifecycleTrace()
        val workspace = LifecycleProbe("workspace", trace)
        val loaderFailure = PluginException(PluginFailureCode.CLEANUP_FAILURE, "loader close failed")
        val loader = LifecycleProbe("loader", trace, loaderFailure)
        val pluginService = LifecycleProbe("plugin-service", trace)
        val runService = LifecycleProbe("run-service", trace)
        val dispatcherOwner = LifecycleProbe("dispatcher", trace)
        val invocationOwner = LifecycleProbe("invocation", trace)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val registry = FakeRunSessionRegistry(
            listOf(dispatcher {
                entered.complete(Unit)
                release.await()
                OperationOutcome.Completed(OperationValue.Null, ExternalEffectState.NONE)
            }),
            listOf(workspace, loader, pluginService, runService, dispatcherOwner, invocationOwner),
        )
        val invocation = async { registry.invoke(call("live")) }
        entered.await()

        assertFailsWith<IllegalStateException> { registry.close() }
        release.complete(Unit)
        invocation.await()
        registry.close()
        registry.close()

        assertEquals(
            listOf("invocation", "dispatcher", "run-service", "plugin-service", "workspace"),
            trace.closedOwners(),
        )
        assertEquals(listOf("loader"), trace.failedOwners())
        assertEquals(
            listOf("invocation", "dispatcher", "run-service", "plugin-service", "loader", "workspace"),
            trace.events
                .filter { it.kind == LifecycleEventKind.CLOSED || it.kind == LifecycleEventKind.CLOSE_FAILED }
                .map { it.owner },
        )
        assertEquals(listOf("loader"), registry.cleanupResult?.failures?.map { it.owner })
        LifecycleFixtures.requireClosedExactlyOnceInReverse(
            listOf(workspace, loader, pluginService, runService, dispatcherOwner, invocationOwner),
            trace,
        )
        assertFailsWith<IllegalStateException> { registry.invoke(call("after-close")) }
        Unit
    }

    private class SharedService {
        val requests = mutableListOf<String>()

        suspend fun execute(request: String): OperationOutcome<String> {
            requests += request
            return OperationOutcome.Completed("result:$request", ExternalEffectState.APPLIED)
        }
    }

    private fun dispatcher(invoke: suspend (OperationCall) -> OperationCallResult): OperationDispatcher =
        object : OperationDispatcher {
            override val descriptor: OperationSurfaceDescriptor = SURFACE
            override suspend fun invoke(call: OperationCall): OperationCallResult = invoke(call)
        }

    private fun call(request: String): OperationCall = OperationCall(
        REF,
        OperationValue.StringValue(request),
    )

    private fun effectOf(outcome: OperationCallResult): ExternalEffectState = when (outcome) {
        is OperationOutcome.Completed -> outcome.effect
        is OperationOutcome.Refused -> ExternalEffectState.NONE
        is OperationOutcome.Failed -> outcome.effect
        is OperationOutcome.Cancelled -> outcome.effect
        is OperationOutcome.Unknown -> outcome.effect
    }

    private companion object {
        val SURFACE_ID = OperationSurfaceId("dev.fixture", "attack")
        val REF = OperationRef(SURFACE_ID, OperationId("run"))
        val SURFACE = OperationSurfaceDescriptor(
            SURFACE_ID,
            "surface.attack",
            "dev.fixture.AttackOperations",
            listOf(
                OperationDescriptor(
                    REF,
                    "operation.run",
                    OperationType.Builtin(BuiltinOperationType.STRING, false),
                    OperationType.Builtin(BuiltinOperationType.STRING, true),
                    setOf(ExecutionDomain.APP),
                ),
            ),
        )
    }
}
