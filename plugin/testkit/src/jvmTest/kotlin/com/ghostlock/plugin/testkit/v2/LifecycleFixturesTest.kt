package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.api.v2.PluginException
import com.ghostlock.plugin.api.v2.PluginFailureCode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LifecycleFixturesTest {
    @Test
    fun partialConstructionClosesEveryAcquiredOwnerOnceInReverse() {
        val trace = LifecycleTrace()
        val workspace = LifecycleProbe("workspace", trace)
        val classloader = LifecycleProbe("classloader", trace)
        val dependency = LifecycleProbe("dependency", trace)

        val result = LifecycleFixtures.closeInReverse(listOf(workspace, classloader, dependency))

        assertTrue(result.succeeded)
        assertEquals(listOf("dependency", "classloader", "workspace"), trace.closedOwners())
        LifecycleFixtures.requireClosedExactlyOnceInReverse(listOf(workspace, classloader, dependency), trace)
    }

    @Test
    fun closeFailureDoesNotPreventRemainingReverseCleanup() {
        val trace = LifecycleTrace()
        val workspace = LifecycleProbe("workspace", trace)
        val cleanupFailure = PluginException(PluginFailureCode.CLEANUP_FAILURE, "close failed")
        val classloader = LifecycleProbe("classloader", trace, cleanupFailure)
        val session = LifecycleProbe("session", trace)

        val result = LifecycleFixtures.closeInReverse(listOf(workspace, classloader, session))

        assertFalse(result.succeeded)
        assertEquals(listOf("classloader"), result.failures.map { it.owner })
        assertTrue(result.failures.single().error === cleanupFailure)
        assertEquals(listOf("session", "workspace"), trace.closedOwners())
        assertEquals(listOf("classloader"), trace.failedOwners())
        LifecycleFixtures.requireClosedExactlyOnceInReverse(listOf(workspace, classloader, session), trace)
    }

    @Test
    fun oneShotExecutionConcurrentStopAndCloseRulesAreExact() {
        val lifecycle = OneShotLifecycleFixture()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = thread(start = true) {
            lifecycle.execute { cancelled ->
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                assertTrue(cancelled())
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        val stopThreads = List(8) { thread(start = true) { lifecycle.requestStop() } }
        stopThreads.forEach(Thread::join)
        assertEquals(OneShotLifecycleState.STOP_REQUESTED, lifecycle.state)
        assertEquals(1, lifecycle.stopSignalCount)
        val liveClose = assertFailsWith<PluginException> { lifecycle.close() }
        assertEquals(PluginFailureCode.CONTRACT_FAILURE, liveClose.code())

        release.countDown()
        worker.join()
        assertEquals(OneShotLifecycleState.TERMINAL, lifecycle.state)
        assertFailsWith<PluginException> { lifecycle.execute { } }
        lifecycle.close()
        lifecycle.close()
        assertEquals(OneShotLifecycleState.CLOSED, lifecycle.state)
    }

    @Test
    fun firstCloseFailureStillMakesLifecycleTerminalAndSecondCloseIsNoOp() {
        val lifecycle = OneShotLifecycleFixture(failFirstClose = true)
        val failure = assertFailsWith<PluginException> { lifecycle.close() }
        assertEquals(PluginFailureCode.CLEANUP_FAILURE, failure.code())
        assertEquals(OneShotLifecycleState.CLOSED, lifecycle.state)
        lifecycle.close()
    }

    @Test
    fun stopBeforeExecuteMakesOneShotTerminalWithoutRunningWork() {
        val lifecycle = OneShotLifecycleFixture()
        lifecycle.requestStop()
        assertEquals(OneShotLifecycleState.TERMINAL, lifecycle.state)
        assertFailsWith<PluginException> { lifecycle.execute { error("must not execute") } }
        lifecycle.close()
    }
}
