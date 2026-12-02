package com.ghostlock.plugin.ui.v2

import java.util.jar.JarInputStream
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiReplacementAarContractTest {
    @Test
    fun `android artifact exposes replacement UI roles without retired umbrella API`() {
        val aarPath = requireNotNull(System.getProperty("ghostlock.plugin.ui.android.aar"))
        val classes = ZipFile(aarPath).use { aar ->
            val entry = requireNotNull(aar.getEntry("classes.jar"))
            JarInputStream(aar.getInputStream(entry)).use { jar ->
                buildSet {
                    while (true) {
                        val name = jar.nextJarEntry?.name ?: break
                        add(name)
                    }
                }
            }
        }

        assertTrue("com/ghostlock/plugin/ui/v2/InteractiveConfigurationSourceFactory.class" in classes)
        assertTrue("com/ghostlock/plugin/ui/v2/ConsumerUiFactory.class" in classes)
        assertTrue("com/ghostlock/plugin/ui/v2/PluginNavigation.class" in classes)
        assertFalse("com/ghostlock/plugin/ui/v2/PluginUiApi.class" in classes)
    }
}
