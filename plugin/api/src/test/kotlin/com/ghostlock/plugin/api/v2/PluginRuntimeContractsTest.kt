package com.ghostlock.plugin.api.v2

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginRuntimeContractsTest {
    @Test
    fun `runtime keys preserve exact JVM class identity`() {
        val point = ExtensionPointName("dev.fixture.point", Contract::class.java)
        val service = ServiceKey(Contract::class.java)

        assertSame(Contract::class.java, point.type)
        assertSame(Contract::class.java, service.type)
    }

    @Test
    fun `state contract exposes typed current and observable state`() {
        val component = StateComponent()
        assertEquals(State(1), component.getState())
        assertEquals(State(1), component.state.value)

        component.loadState(State(2))
        assertEquals(State(2), component.state.value)
    }

    @Test
    fun `failure identity cannot cross plugin ownership`() {
        val target = PluginRuntimeTarget(PluginPlatform.ANDROID, PluginArchitecture.ARM64, 31)
        val plugin = PluginIdentity("dev.fixture", 1, target, "11".repeat(32))
        val other = PluginIdentity("dev.other", 1, target, "22".repeat(32))

        assertThrows(IllegalArgumentException::class.java) {
            PluginFailure(
                plugin,
                ModuleIdentity(other, "main"),
                "service",
                PluginFailurePhase.CONSTRUCT,
                "failed",
            )
        }
    }

    private interface Contract

    private data class State(val value: Int)

    private class StateComponent : PluginStateComponent<State> {
        override val state = MutableStateFlow(State(1))

        override fun getState(): State = state.value

        override fun validate(state: State): List<StateIssue> = emptyList()

        override fun loadState(state: State) {
            this.state.value = state
        }
    }
}
