package com.ghostlock.plugin.ui.v2

import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ConfigurationRecordId
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.OperationSurfaceId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class UiContractTest {
    @Test
    fun backendAndCustomDraftsRetainApprovedDataClassShape() {
        val configuration = configuration()
        val artifact = artifact()
        val configurations = listOf<ConfigurationRef<*>>(configuration)
        val artifacts = listOf(artifact)
        val backend = BackendRunDraft(Any(), configurations, artifacts, ExecutionDomain.APP)
        val custom = CustomRunDraft(
            artifact,
            SurfaceSelection.AllCompatible,
            configurations,
            artifacts,
            ExecutionDomain.DESKTOP_CHILD,
        )

        assertEquals(backend, backend.copy())
        assertEquals(configurations, backend.component2())
        assertEquals(artifacts, backend.component3())
        assertEquals(custom, custom.copy())
        assertEquals(configurations, custom.component3())
        assertEquals(artifacts, custom.component4())
    }

    @Test
    fun explicitSurfaceSelectionIsNonemptyDataClass() {
        val surface = OperationSurfaceId("dev.fixture", "memory")
        val source = setOf(surface)
        val selection = SurfaceSelection.Explicit(source)
        assertEquals(setOf(surface), selection.ids)
        assertEquals(selection, selection.copy())
        assertFailsWith<IllegalArgumentException> { SurfaceSelection.Explicit(emptySet()) }
    }

    @Test
    fun onlyDecision06TopLevelUiRolesRemain() {
        listOf(
            "BackendProviderUiEntryPoint",
            "ToolUiEntryPoint",
            "ProviderUiSnapshot",
            "ToolUiSnapshot",
            "UserArtifactExchange",
            "WebUiSession",
        ).forEach { simpleName ->
            assertFailsWith<ClassNotFoundException> {
                Class.forName("com.ghostlock.plugin.ui.v2.$simpleName")
            }
        }
        assertFalse(BackendUiSession::class.java.methods.any { it.name == "freeze" })
        assertFalse(CustomUiSession::class.java.methods.any { it.name == "freezeScript" })
    }

    private fun configuration(): ConfigurationRef<Any> = ConfigurationRef(
        ConfigurationRecordId("record-1"),
        ConfigurationTypeId("dev.fixture", "profile"),
        "11".repeat(32),
    )

    private fun artifact(): ArtifactRef = ArtifactRef(
        "artifact-1",
        "script",
        "22".repeat(32),
    )
}
