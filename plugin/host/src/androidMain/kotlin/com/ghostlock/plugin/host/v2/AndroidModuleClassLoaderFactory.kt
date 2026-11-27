package com.ghostlock.plugin.host.v2

import dalvik.system.DexClassLoader
import dalvik.system.DexFile
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections

class AndroidModuleClassLoaderFactory(
    private val optimizedDirectory: Path,
) : ModuleClassLoaderFactory {
    override fun open(
        source: ModuleCodeSource,
        dependencies: List<ModuleRuntimeClassLoader>,
        platformLoader: ClassLoader,
    ): ModuleRuntimeClassLoader {
        Files.createDirectories(optimizedDirectory)
        source.codeRoots.forEach { require(Files.isRegularFile(it)) { "code root is not a file: $it" } }
        val names = linkedSetOf<String>()
        source.codeRoots.forEach { root -> names += dexClassNames(root) }
        val dexPath = source.codeRoots.joinToString(File.pathSeparator)
        return AndroidDependencyClassLoader(
            dexPath,
            optimizedDirectory.toString(),
            dependencies,
            platformLoader,
            names,
        )
    }
}

@Suppress("DEPRECATION")
private fun dexClassNames(root: Path): List<String> {
    val dex = DexFile(root.toFile())
    return try {
        val names = ArrayList<String>()
        val entries = dex.entries()
        while (entries.hasMoreElements()) names += entries.nextElement()
        names
    } finally {
        dex.close()
    }
}

private class AndroidDependencyClassLoader(
    dexPath: String,
    optimizedDirectory: String,
    private val dependencies: List<ModuleRuntimeClassLoader>,
    private val platformLoader: ClassLoader,
    classNames: Set<String>,
) : DexClassLoader(dexPath, optimizedDirectory, null, ClassLoader.getSystemClassLoader().parent),
    ModuleRuntimeClassLoader {
    override val classLoader: ClassLoader get() = this
    override val ownedClassNames: Set<String> = Collections.unmodifiableSet(classNames.toSet())
    override val visibleClassNames: Set<String> = Collections.unmodifiableSet(
        dependencies.flatMapTo(linkedSetOf()) { it.visibleClassNames }.apply { addAll(ownedClassNames) },
    )

    @Synchronized
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        findLoadedClass(name)?.let { return it }
        val loaded = if (isPlatformClass(name)) {
            platformLoader.loadClass(name)
        } else {
            dependencies.firstNotNullOfOrNull { dependency ->
                try {
                    dependency.classLoader.loadClass(name)
                } catch (_: ClassNotFoundException) {
                    null
                }
            } ?: findClass(name)
        }
        if (resolve && loaded.classLoader === this) resolveClass(loaded)
        return loaded
    }

    override fun findResource(name: String): URL? =
        dependencies.firstNotNullOfOrNull { it.classLoader.getResource(name) } ?: super.findResource(name)

    override fun close() = Unit
}
