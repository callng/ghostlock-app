package com.ghostlock.app.plugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.host.v2.AndroidModuleClassLoaderFactory
import com.ghostlock.plugin.host.v2.ModuleCodeSource
import com.ghostlock.plugin.host.v2.RuntimeModuleId
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidModuleClassLoaderFactoryTest {
    @Test
    fun loadsClassFromTestApkWithAnIndependentDexClassLoader() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val testApk = Path.of(instrumentation.context.applicationInfo.sourceDir)
        val optimizedDirectory = instrumentation.targetContext.cacheDir.resolve("h2-dex").toPath()
        val loader = AndroidModuleClassLoaderFactory(optimizedDirectory).open(
            source = ModuleCodeSource(RuntimeModuleId("dev.ghostlock.h2.avd", "main"), listOf(testApk)),
            dependencies = emptyList(),
            platformLoader = requireNotNull(PluginContext::class.java.classLoader),
        )

        loader.use {
            val loaded = it.classLoader.loadClass(DexFixture::class.java.name)
            assertNotSame(DexFixture::class.java, loaded)
            val instance = loaded.getDeclaredConstructor().newInstance()
            assertEquals("avd", loaded.getMethod("value").invoke(instance))
        }
    }
}

class DexFixture {
    fun value(): String = "avd"
}
