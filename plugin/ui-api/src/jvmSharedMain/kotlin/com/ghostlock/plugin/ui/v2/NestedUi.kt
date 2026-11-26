package com.ghostlock.plugin.ui.v2

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.*

interface BackendProviderUiDirectory {
    fun candidates(slotId: String): List<ProviderUiDescriptor>

    fun select(slotId: String, provider: ExactComponentRef): BackendProviderUiHandle

    fun current(slotId: String): BackendProviderUiHandle?

    fun release(slotId: String)
}

interface BackendProviderUiHandle {
    val descriptor: ProviderUiDescriptor

    @Composable
    fun status(): UiStatus

    @Composable
    fun Content()

    fun freeze(expectedRevision: Long): ProviderUiSnapshot
}

interface ToolUiDirectory {
    fun descriptor(dependencySlotId: String): ToolUiDescriptor

    fun selectUi(dependencySlotId: String): ToolUiHandle

    fun currentUi(dependencySlotId: String): ToolUiHandle?

    fun releaseUi(dependencySlotId: String)
}

interface ToolUiHandle {
    val tool: ExactComponentRef

    @Composable
    fun status(): UiStatus

    @Composable
    fun Content()

    fun freeze(expectedRevision: Long): ToolUiSnapshot
}
