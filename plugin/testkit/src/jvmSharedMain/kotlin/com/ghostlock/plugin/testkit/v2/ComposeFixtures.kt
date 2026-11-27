package com.ghostlock.plugin.testkit.v2

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class ComposeFixtureHost : AutoCloseable {
    private val frameClock = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(System.nanoTime())
    }
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Unconfined + frameClock)
    private val recomposer = Recomposer(scope.coroutineContext)
    private val composition = Composition(UnitApplier(), recomposer)
    private val runner: Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        recomposer.runRecomposeAndApplyChanges()
    }
    private val closed = AtomicBoolean(false)
    fun setContent(content: @Composable () -> Unit) {
        check(!closed.get()) { "ComposeFixtureHost is closed" }
        composition.setContent(content)
        awaitIdle()
    }

    fun awaitIdle() {
        check(!closed.get()) { "ComposeFixtureHost is closed" }
        runBlocking(frameClock) { recomposer.awaitIdle() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        composition.dispose()
        recomposer.close()
        runBlocking { runner.cancelAndJoin() }
        scope.cancel()
    }

    private class UnitApplier : AbstractApplier<Unit>(Unit) {
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
        override fun remove(index: Int, count: Int) = Unit
    }
}
