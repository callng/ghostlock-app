package com.ghostlock.plugin.ui.v2

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.ArtifactManager
import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ConfigurationManager
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.OperationSurfaceId
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PreparationManager

interface PluginNavigation {
    fun open(route: String)

    fun back(): Boolean
}

interface PluginUiContext {
    val plugin: PluginContext
    val extension: ExactExtensionRef
    val configurations: ConfigurationManager
    val artifacts: ArtifactManager
    val preparations: PreparationManager
    val navigation: PluginNavigation
}

interface BackendUiContext : PluginUiContext

fun interface BackendUiFactory {
    fun create(context: BackendUiContext): BackendUiSession
}

interface BackendUiSession : AutoCloseable {
    @Composable
    fun Content()

    suspend fun buildRunDraft(): BackendRunDraft

    override fun close()
}

data class BackendRunDraft(
    val typedInput: Any,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
    val executionDomain: ExecutionDomain,
)

fun interface CustomUiFactory {
    fun create(context: PluginUiContext): CustomUiSession
}

interface CustomUiSession : AutoCloseable {
    @Composable
    fun Content()

    suspend fun buildRunDraft(): CustomRunDraft

    override fun close()
}

sealed interface SurfaceSelection {
    data object AllCompatible : SurfaceSelection

    data class Explicit(val ids: Set<OperationSurfaceId>) : SurfaceSelection {
        init {
            require(ids.isNotEmpty()) { "explicit surface selection must not be empty" }
        }
    }
}

data class CustomRunDraft(
    val script: ArtifactRef,
    val surfaces: SurfaceSelection,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
    val executionDomain: ExecutionDomain,
)
