package com.ghostlock.plugin.api.v2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkSeamContractsTest {
    @Test
    fun exactAndStableExtensionIdentityUsePluginModulePointAndId() {
        val first = extension(plugin(version = 1, root = "11".repeat(32)))
        val updatedVersion = extension(plugin(version = 2, root = "11".repeat(32)))
        val updatedTarget = extension(
            plugin(
                version = 1,
                root = "11".repeat(32),
                architecture = PluginArchitecture.X86_64,
            ),
        )
        val updatedContent = extension(plugin(version = 1, root = "22".repeat(32)))
        val anotherPlugin = extension(plugin(id = "dev.another", version = 1, root = "11".repeat(32)))
        val anotherPoint = first.copy(extensionPointId = "dev.fixture.provider")
        val anotherModule = first.copy(moduleId = "content")

        listOf(updatedVersion, updatedTarget, updatedContent).forEach { updated ->
            assertNotEquals(first, updated)
            assertEquals(first.stable(), updated.stable())
        }
        assertNotEquals(first, anotherPlugin)
        assertNotEquals(first.stable(), anotherPlugin.stable())
        assertNotEquals(first, anotherPoint)
        assertNotEquals(first.stable(), anotherPoint.stable())
        assertNotEquals(first, anotherModule)
        assertNotEquals(first.stable(), anotherModule.stable())
    }

    @Test
    fun extensionAndResourceIdentifiersUseManifestGrammar() {
        val plugin = plugin()
        assertThrows(IllegalArgumentException::class.java) {
            ExactExtensionRef(plugin, "main", "bad/point", "backend")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginResourceRef(plugin, "main", "bad/resource")
        }
    }

    @Test
    fun configurationAndArtifactOriginsRetainExactProducer() {
        val importer = extension(plugin())
        val sameLocalIdInAnotherModule = importer.copy(moduleId = "importers")
        val resource = PluginResourceRef(plugin(), "main", "default.profile")
        assertEquals(importer, ConfigurationOrigin.UserImport(importer).importer)
        assertNotEquals(
            ConfigurationOrigin.UserImport(importer),
            ConfigurationOrigin.UserImport(sameLocalIdInAnotherModule),
        )
        assertEquals(importer, ConfigurationOrigin.Preparation(importer).tool)
        assertEquals(resource, ConfigurationOrigin.Package(resource).resource)

        val artifact = ArtifactRef("artifact-1", "kernel.ko", "33".repeat(32))
        assertEquals(importer, ArtifactOrigin.UserCreated(importer).owner)
        assertEquals(importer, ArtifactOrigin.Derived(artifact, importer).producer)
    }

    @Test
    fun configurationSnapshotRetainsApprovedDataClassShape() {
        val bytes = byteArrayOf(1, 2, 3)
        val ref = ConfigurationRef<Any>(
            ConfigurationRecordId("record-1"),
            ConfigurationTypeId("dev.fixture", "profile"),
            "44".repeat(32),
        )
        val snapshot = ConfigurationSnapshot(ref, "application/json", bytes)
        val replacement = byteArrayOf(4, 5, 6)
        val copied = snapshot.copy(jsonBytes = replacement)
        assertEquals(ref, snapshot.component1())
        assertEquals("application/json", snapshot.component2())
        assertArrayEquals(bytes, snapshot.component3())
        assertArrayEquals(replacement, copied.jsonBytes)
    }

    @Test
    fun scalarPluginValueHasNoObjectStoreTags() {
        val names = PluginValue.Tag.entries.map(Enum<*>::name)
        assertFalse("DOCUMENT_REF" in names)
        assertFalse("ARTIFACT_REF" in names)
        assertTrue("OBJECT" in names)
    }

    @Test
    fun supersededPublicTypesAreAbsent() {
        listOf(
            "ExactPackageRef",
            "ExactComponentRef",
            "PluginComponentKind",
            "PluginDocumentHandle",
            "PluginArtifactHandle",
            "PluginValueWire",
            "PluginCapabilityHandle",
            "RawMemory",
        ).forEach { simpleName ->
            assertThrows(ClassNotFoundException::class.java) {
                Class.forName("com.ghostlock.plugin.api.v2.$simpleName")
            }
        }
    }
}

private fun plugin(
    id: String = "dev.fixture",
    version: Long = 1,
    root: String = "00".repeat(32),
    architecture: PluginArchitecture = PluginArchitecture.ARM64,
): PluginIdentity = PluginIdentity(
    id,
    version,
    PluginRuntimeTarget(PluginPlatform.ANDROID, architecture, 31),
    root,
)

private fun extension(plugin: PluginIdentity): ExactExtensionRef = ExactExtensionRef(
    plugin,
    "main",
    "ghostlock.backend",
    "backend",
)
