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
    "BackendRunDraft",
    "BackendUiContext",
    "BackendUiFactory",
    "BackendUiSession",
    "CustomRunDraft",
    "CustomUiFactory",
    "CustomUiSession",
    "PluginNavigation",
    "PluginUiApi",
    "PluginUiContext",
    "SurfaceSelection",
    "SurfaceSelection\$AllCompatible",
    "SurfaceSelection\$Explicit",
)
