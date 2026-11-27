package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.testkit.v2.InvalidPackageCase
import com.ghostlock.plugin.testkit.v2.PluginPackageFixtures
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.io.path.isWritable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginPackageStorageTest {
    @Test
    fun `installer expands verified package and scanner needs no source zip`() {
        val root = createTempDirectory("plugin-host-install")
        val archive = PluginPackageFixtures.validModularManifestArchive().writeTo(root.resolve("fixture.glplugin.zip"))
        val installed = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)

        Files.delete(archive)
        val inventory = PluginInventoryScanner(root).scan()

        assertEquals(listOf(installed.identity), inventory.packages.map { it.identity })
        assertTrue(inventory.invalid.isEmpty())
        assertEquals(
            root.resolve("plugins/dev.ghostlock.fixture/${installed.identity.directoryName}"),
            installed.directory,
        )
        assertFalse(installed.directory.resolve("runtime/main.jar").isWritable())
    }

    @Test
    fun `archive traversal duplicate undeclared and wrong hash never commit`() {
        val cases = listOf(
            InvalidPackageCase.PATH_TRAVERSAL_ENTRY,
            InvalidPackageCase.DUPLICATE_ARCHIVE_ENTRY,
            InvalidPackageCase.UNDECLARED_ARCHIVE_ENTRY,
            InvalidPackageCase.WRONG_FILE_HASH,
            InvalidPackageCase.DUPLICATE_OPERATION_DESCRIPTOR,
        )
        cases.forEach { invalidCase ->
            val root = createTempDirectory("plugin-host-invalid")
            val archive = PluginPackageFixtures.invalid(invalidCase).writeTo(root.resolve("invalid.glplugin.zip"))
            assertFailsWith<IllegalArgumentException>(invalidCase.name) {
                PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
            }
            assertTrue(PluginInventoryScanner(root).scan().packages.isEmpty())
        }
    }

    @Test
    fun `scanner isolates a damaged installed directory`() {
        val root = createTempDirectory("plugin-host-scan")
        val archive = PluginPackageFixtures.validModularManifestArchive().writeTo(root.resolve("fixture.glplugin.zip"))
        val installed = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
        Files.writeString(installed.directory.resolve("i18n/en.properties"), "damaged")

        val inventory = PluginInventoryScanner(root).scan()

        assertTrue(inventory.packages.isEmpty())
        assertEquals(listOf(installed.directory), inventory.invalid.map { it.directory })
    }
}
