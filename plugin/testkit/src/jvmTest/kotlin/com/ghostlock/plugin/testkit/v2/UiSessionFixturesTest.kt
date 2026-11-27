package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.ui.v2.BackendUiFactory
import com.ghostlock.plugin.ui.v2.BackendUiSession
import com.ghostlock.plugin.ui.v2.CustomUiFactory
import com.ghostlock.plugin.ui.v2.CustomUiSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UiSessionFixturesTest {
    @Test
    fun factoriesHaveTheRequiredSinglePluginContextConstructor() {
        listOf(BackendUiFactoryFixture::class.java, CustomUiFactoryFixture::class.java).forEach { type ->
            val constructors = type.constructors.toList()
            assertEquals(1, constructors.size)
            assertTrue(constructors.single().parameterTypes.contentEquals(arrayOf(PluginContext::class.java)))
        }
    }

    @Test
    fun uiContractsExposeBuildRunDraftInsteadOfFreezeSnapshots() {
        assertEquals(BackendUiFactory::class.java, BackendUiFactoryFixture::class.java.interfaces.single())
        assertEquals(CustomUiFactory::class.java, CustomUiFactoryFixture::class.java.interfaces.single())
        assertTrue(BackendUiSession::class.java.methods.any { it.name == "buildRunDraft" })
        assertTrue(CustomUiSession::class.java.methods.any { it.name == "buildRunDraft" })
    }
}
