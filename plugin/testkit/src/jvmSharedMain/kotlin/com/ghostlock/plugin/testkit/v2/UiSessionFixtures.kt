package com.ghostlock.plugin.testkit.v2

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.ui.v2.BackendRunDraft
import com.ghostlock.plugin.ui.v2.BackendUiContext
import com.ghostlock.plugin.ui.v2.BackendUiFactory
import com.ghostlock.plugin.ui.v2.BackendUiSession
import com.ghostlock.plugin.ui.v2.CustomRunDraft
import com.ghostlock.plugin.ui.v2.CustomUiFactory
import com.ghostlock.plugin.ui.v2.CustomUiSession
import com.ghostlock.plugin.ui.v2.PluginUiContext
import com.ghostlock.plugin.ui.v2.SurfaceSelection

class BackendUiFactoryFixture(
    val pluginContext: PluginContext,
) : BackendUiFactory {
    override fun create(context: BackendUiContext): BackendUiSession = object : BackendUiSession {
        @Composable
        override fun Content() = Unit

        override suspend fun buildRunDraft(): BackendRunDraft = BackendRunDraft(
            typedInput = FixtureBackendInput("fixture"),
            configurations = emptyList(),
            artifacts = emptyList(),
            executionDomain = ExecutionDomain.HOST,
        )

        override fun close() = Unit
    }
}

class CustomUiFactoryFixture(
    val pluginContext: PluginContext,
) : CustomUiFactory {
    override fun create(context: PluginUiContext): CustomUiSession = object : CustomUiSession {
        @Composable
        override fun Content() = Unit

        override suspend fun buildRunDraft(): CustomRunDraft = CustomRunDraft(
            script = ArtifactRef("script-1", "script", "00".repeat(32)),
            surfaces = SurfaceSelection.AllCompatible,
            configurations = emptyList(),
            artifacts = emptyList(),
            executionDomain = ExecutionDomain.HOST,
        )

        override fun close() = Unit
    }
}

data class FixtureBackendInput(val value: String)
