package com.ghostlock.plugin.ui.v2

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.*

fun interface BackendUiEntryPoint {
    fun create(context: BackendUiContext): BackendUiSession
}

interface BackendUiSession {
    @Composable
    fun Content()

    fun freeze(expectedRevision: Long): BackendUiSnapshot

    fun close()
}

fun interface BackendProviderUiEntryPoint {
    fun create(context: BackendProviderUiContext): BackendProviderUiSession
}

interface BackendProviderUiSession {
    @Composable
    fun Content()

    fun freeze(expectedRevision: Long): ProviderUiSnapshot

    fun close()
}

fun interface ToolUiEntryPoint {
    fun create(context: ToolUiContext): ToolUiSession
}

interface ToolUiSession {
    @Composable
    fun Content()

    fun freeze(expectedRevision: Long): ToolUiSnapshot

    fun close()
}

fun interface CustomExecutorUiEntryPoint {
    fun create(context: CustomExecutorUiContext): CustomExecutorUiSession
}

interface CustomExecutorUiSession {
    @Composable
    fun Content()

    fun freezeScript(expectedRevision: Long): ScriptArtifact

    fun close()
}
