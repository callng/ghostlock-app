package com.ghostlock.plugin.ui.v2

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class UiAbiBoundaryTest {
    @Test
    fun committedAbiContainsExactlyTheApprovedPublicTypes() {
        val dump = File(requireNotNull(System.getProperty("ghostlock.plugin.ui.api.dump"))).readText()
        val actual = dump.lineSequence()
            .filter { it.startsWith("TYPE ") }
            .map { it.removePrefix("TYPE ").substringBefore(' ').substringAfterLast('.') }
            .toSet()
        assertEquals(APPROVED_PUBLIC_TYPE_NAMES, actual)

        listOf(
            "android.content.",
            "androidx.lifecycle.",
            "androidx.navigation.",
            "java.io.File",
            "java.nio.file.",
            "java.lang.ClassLoader",
            "com.sun.jna.",
        ).forEach { forbidden ->
            assertFalse(forbidden in dump, "public UI ABI leaked $forbidden")
        }
    }

}

val APPROVED_PUBLIC_TYPE_NAMES = setOf(
    "ArtifactSelectionRequest",
    "ArtifactSelectionResult",
    "BackendProviderUiContext",
    "BackendProviderUiDirectory",
    "BackendProviderUiEntryPoint",
    "BackendProviderUiHandle",
    "BackendProviderUiSession",
    "BackendUiContext",
    "BackendUiEntryPoint",
    "BackendUiSession",
    "BackendUiSnapshot",
    "CustomExecutorUiContext",
    "CustomExecutorUiEntryPoint",
    "CustomExecutorUiSession",
    "CustomRuntimeGateway",
    "ObjectSelectionState",
    "PluginStrings",
    "PluginUiApi",
    "PluginUiException",
    "PluginUiStateStore",
    "PreparationController",
    "PreparationInputDescriptors",
    "PreparationInputHandles",
    "PreparationRequest",
    "PreparationRestoreRequest",
    "PreparationRestoreResult",
    "ProviderUiDescriptor",
    "ProviderUiSnapshot",
    "ScriptArtifactStore",
    "ToolUiContext",
    "ToolUiDescriptor",
    "ToolUiDirectory",
    "ToolUiEntryPoint",
    "ToolUiHandle",
    "ToolUiSession",
    "ToolUiSnapshot",
    "UiReadiness",
    "UiStatus",
    "UiStatusSink",
    "UserArtifactExchange",
    "VersionedUiValue",
    "WebUiPlatformHost",
    "WebUiResponse",
    "WebUiSession",
)
