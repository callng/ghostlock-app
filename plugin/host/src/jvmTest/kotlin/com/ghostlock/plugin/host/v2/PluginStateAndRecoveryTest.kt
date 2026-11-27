package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.testkit.v2.PluginPackageFixtures
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginStateAndRecoveryTest {
    @Test
    fun `one corrupt selection does not damage another selection`() {
        val root = createTempDirectory("plugin-host-selection")
        val store = PluginSelectionStore(root)
        val a = installData(root, "dev.fixture.a")
        val b = installData(root, "dev.fixture.b")
        store.write(selection(a))
        store.write(selection(b))
        Files.writeString(root.resolve("selections/dev.fixture.a.json"), "{")

        val snapshot = store.readAll()

        assertEquals(setOf("dev.fixture.a"), snapshot.corruptPluginIds)
        assertEquals(b.identity, snapshot.selections.getValue("dev.fixture.b").selected)
        assertNull(snapshot.selections["dev.fixture.a"])

        val result = PluginSetResolver(
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        ).build(
            PluginInventoryScanner(root).scan(),
            snapshot,
            DisabledPluginsSnapshot.Available(emptySet()),
        )
        assertEquals(listOf("dev.fixture.b"), result.pluginSet.plugins.map { it.installed.identity.pluginId })
        result.pluginSet.close()
    }

    @Test
    fun `unreadable disabled state forces an empty minimal PluginSet`() {
        val root = createTempDirectory("plugin-host-disabled")
        val installed = installData(root, "dev.fixture.external")
        PluginSelectionStore(root).write(selection(installed))
        Files.createDirectory(root.resolve("disabled-plugins.txt"))
        val disabled = DisabledPluginsStore(root).read()

        val result = PluginSetResolver(
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        ).build(
            PluginInventoryScanner(root).scan(),
            PluginSelectionStore(root).readAll(),
            disabled,
        )

        assertIs<DisabledPluginsSnapshot.FailSafe>(disabled)
        assertTrue(result.pluginSet.plugins.isEmpty())
        assertTrue(result.minimalHostReason != null)
        result.pluginSet.close()
    }

    @Test
    fun `explicit disabled repair keeps fail-safe until abnormal state is isolated`() {
        val root = createTempDirectory("plugin-host-disabled-repair")
        val installed = installData(root, "dev.fixture.repair")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(installed.identity, PluginSelectionSource.EXTERNAL)
        Files.createDirectory(root.resolve("disabled-plugins.txt"))

        val minimal = manager.buildPluginSet()
        assertTrue(minimal.pluginSet.plugins.isEmpty())
        manager.markReady(minimal.pluginSet)
        minimal.pluginSet.close()
        manager.repairDisabled(emptySet())
        val repaired = manager.buildPluginSet()

        assertNull(repaired.minimalHostReason)
        assertEquals(listOf("dev.fixture.repair"), repaired.pluginSet.plugins.map { it.installed.identity.pluginId })
        repaired.pluginSet.close()
    }

    @Test
    fun `dangling disabled state link is fail-safe rather than treated as missing`() {
        val root = createTempDirectory("plugin-host-disabled-link")
        Files.createSymbolicLink(root.resolve("disabled-plugins.txt"), root.resolve("missing-disabled-state"))

        assertIs<DisabledPluginsSnapshot.FailSafe>(DisabledPluginsStore(root).read())
    }

    @Test
    fun `bundled directory committed before selection is reconciled without overriding disabled`() {
        val root = createTempDirectory("plugin-host-builtin")
        val archive = PluginPackageFixtures.validModularManifestArchive().writeTo(root.resolve("builtin.glplugin.zip"))
        val installed = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
        val disabled = DisabledPluginsStore(root).also { it.replace(setOf(installed.identity.pluginId)) }

        val created = PluginSelectionStore(root).reconcileBundled(
            inventory = PluginInventoryScanner(root).scan(),
            bundledIdentities = setOf(installed.identity),
            compatibility = ANDROID_ARM64_HOST,
            disabled = disabled.read(),
        )

        assertEquals(installed.identity, created.single().selected)
        val result = PluginSetResolver(
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        ).build(
            PluginInventoryScanner(root).scan(),
            PluginSelectionStore(root).readAll(),
            disabled.read(),
        )
        assertTrue(result.pluginSet.plugins.isEmpty())
        assertEquals("plugin is disabled", result.unavailable[installed.identity.pluginId])
        result.pluginSet.close()
    }

    @Test
    fun `bundled reconciliation never selects an unrelated external directory`() {
        val root = createTempDirectory("plugin-host-builtin-scope")
        val bundled = installData(root, "dev.fixture.bundled")
        installData(root, "dev.fixture.external")

        val created = PluginSelectionStore(root).reconcileBundled(
            inventory = PluginInventoryScanner(root).scan(),
            bundledIdentities = setOf(bundled.identity),
            compatibility = ANDROID_ARM64_HOST,
            disabled = DisabledPluginsSnapshot.Available(emptySet()),
        )

        assertEquals(listOf("dev.fixture.bundled"), created.map { it.pluginId })
        assertEquals(setOf("dev.fixture.bundled"), PluginSelectionStore(root).readAll().selections.keys)
    }

    @Test
    fun `startup marker enters minimal Host until a ready cycle clears it`() {
        val root = createTempDirectory("plugin-host-startup")
        val installed = installData(root, "dev.fixture.startup")
        PluginSelectionStore(root).write(selection(installed))
        val first = PluginManager(root, ANDROID_ARM64_HOST).buildPluginSet()
        assertNull(first.minimalHostReason)

        val afterCrash = PluginManager(root, ANDROID_ARM64_HOST).buildPluginSet()
        assertTrue(afterCrash.pluginSet.plugins.isEmpty())
        assertTrue(afterCrash.minimalHostReason != null)
        afterCrash.pluginSet.close()

        PluginManager(root, ANDROID_ARM64_HOST).markReady(first.pluginSet)
        first.pluginSet.close()
        val recovered = PluginManager(root, ANDROID_ARM64_HOST).buildPluginSet()
        assertNull(recovered.minimalHostReason)
        recovered.pluginSet.close()
    }

    @Test
    fun `rollback is explicit and only selects an intact last-known-good payload`() {
        val root = createTempDirectory("plugin-host-rollback")
        val v1 = installData(root, "dev.fixture.rollback")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(v1.identity, PluginSelectionSource.EXTERNAL)
        val first = manager.buildPluginSet()
        manager.markReady(first.pluginSet)
        first.pluginSet.close()
        val v2 = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(
                root.resolve("rollback-v2.glplugin.zip"),
                "dev.fixture.rollback",
                versionCode = 2,
            ),
        )
        manager.select(v2.identity, PluginSelectionSource.EXTERNAL)

        val rolledBack = manager.rollbackToLastKnownGood("dev.fixture.rollback")

        assertEquals(v1.identity, rolledBack.identity)
        assertEquals(v1.identity, manager.selectionSnapshot().selections.getValue("dev.fixture.rollback").selected)
    }

    @Test
    fun `markReady never overwrites a newer selection and missing payload never auto-rolls back`() {
        val root = createTempDirectory("plugin-host-ready-race")
        val v1 = installData(root, "dev.fixture.ready")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(v1.identity, PluginSelectionSource.EXTERNAL)
        val v1Set = manager.buildPluginSet()
        assertNull(manager.selectionSnapshot().selections.getValue(v1.identity.pluginId).lastKnownGood)
        val v2 = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(root.resolve("ready-v2.glplugin.zip"), v1.identity.pluginId, versionCode = 2),
        )
        manager.select(v2.identity, PluginSelectionSource.EXTERNAL)

        manager.markReady(v1Set.pluginSet)

        val afterReady = manager.selectionSnapshot().selections.getValue(v1.identity.pluginId)
        assertEquals(v2.identity, afterReady.selected)
        assertNull(afterReady.lastKnownGood)
        v1Set.pluginSet.close()

        manager.select(v1.identity, PluginSelectionSource.EXTERNAL)
        val readyV1Set = manager.buildPluginSet()
        manager.markReady(readyV1Set.pluginSet)
        readyV1Set.pluginSet.close()
        manager.select(v2.identity, PluginSelectionSource.EXTERNAL)
        Files.writeString(v2.directory.resolve("manifest.json"), "damaged")
        val unavailable = manager.buildPluginSet()
        assertTrue(v1.identity.pluginId in unavailable.unavailable)
        val failedSelection = manager.selectionSnapshot().selections.getValue(v1.identity.pluginId)
        assertEquals(v2.identity, failedSelection.selected)
        assertEquals(v1.identity, failedSelection.lastKnownGood)
        unavailable.pluginSet.close()

        Files.writeString(v1.directory.resolve("manifest.json"), "damaged")
        assertFailsWith<IllegalArgumentException> { manager.rollbackToLastKnownGood(v1.identity.pluginId) }
    }

    @Test
    fun `deferred uninstall marker survives manager restart`() {
        val root = createTempDirectory("plugin-host-deferred-delete")
        val installed = installData(root, "dev.fixture.deferred")
        val firstRetention = InstalledDirectoryRetention(root.resolve("plugins"))
        val store = PluginSelectionStore(root).also { it.write(selection(installed)) }
        val active = PluginSetResolver(ANDROID_ARM64_HOST, firstRetention).build(
            PluginInventoryScanner(root).scan(),
            store.readAll(),
            DisabledPluginsSnapshot.Available(emptySet()),
        )
        assertTrue(!firstRetention.requestDeletion(installed.directory, installed.identity))

        val restarted = InstalledDirectoryRetention(root.resolve("plugins"))
        assertTrue(restarted.recoverPendingDeletions().isEmpty())
        assertTrue(Files.notExists(installed.directory))
        active.pluginSet.close()
    }

    @Test
    fun `failed deferred cleanup keeps marker for a later retry`() {
        val root = createTempDirectory("plugin-host-deferred-retry")
        val installed = installData(root, "dev.fixture.retry")
        val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        val store = PluginSelectionStore(root).also { it.write(selection(installed)) }
        val active = PluginSetResolver(ANDROID_ARM64_HOST, retention).build(
            PluginInventoryScanner(root).scan(),
            store.readAll(),
            DisabledPluginsSnapshot.Available(emptySet()),
        )
        assertTrue(!retention.requestDeletion(installed.directory, installed.identity))
        val markerRoot = root.resolve("pending-deletions")
        Files.setPosixFilePermissions(markerRoot, PosixFilePermissions.fromString("r-x------"))

        assertFailsWith<Exception> { active.pluginSet.close() }
        assertTrue(Files.list(markerRoot).use { paths -> paths.anyMatch { it.fileName.toString().endsWith(".pending") } })

        Files.setPosixFilePermissions(markerRoot, PosixFilePermissions.fromString("rwx------"))
        val restarted = InstalledDirectoryRetention(root.resolve("plugins"))
        assertTrue(restarted.recoverPendingDeletions().isEmpty())
        assertTrue(Files.notExists(installed.directory))
    }

    @Test
    fun `restart revalidates tombstone identity before deletion`() {
        val root = createTempDirectory("plugin-host-tombstone-identity")
        val installed = installData(root, "dev.fixture.tombstone")
        val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        val retained = retention.retain(listOf(installed.directory))
        assertTrue(!retention.requestDeletion(installed.directory, installed.identity))

        val marker = Files.list(root.resolve("pending-deletions")).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".pending") }.toList().single()
        }
        val tombstone = marker.resolveSibling(marker.fileName.toString().removeSuffix(".pending") + ".payload")
        Files.move(installed.directory, tombstone)
        Files.writeString(tombstone.resolve("manifest.json"), "damaged")

        val failures = InstalledDirectoryRetention(root.resolve("plugins")).recoverPendingDeletions()
        assertEquals(1, failures.size)
        assertTrue(Files.isDirectory(tombstone))
        assertTrue(Files.isRegularFile(marker))
        assertFailsWith<IllegalArgumentException> { retained.close() }
    }

    @Test
    fun `restart deletes an exact tombstone left after atomic move`() {
        val root = createTempDirectory("plugin-host-tombstone-retry")
        val installed = installData(root, "dev.fixture.tombstone.retry")
        val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        val retained = retention.retain(listOf(installed.directory))
        assertTrue(!retention.requestDeletion(installed.directory, installed.identity))

        val marker = Files.list(root.resolve("pending-deletions")).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".pending") }.toList().single()
        }
        val tombstone = marker.resolveSibling(marker.fileName.toString().removeSuffix(".pending") + ".payload")
        Files.move(installed.directory, tombstone)

        assertTrue(InstalledDirectoryRetention(root.resolve("plugins")).recoverPendingDeletions().isEmpty())
        assertTrue(Files.notExists(tombstone))
        assertTrue(Files.notExists(marker))
        retained.close()
    }

    @Test
    fun `disabled and selection changes affect only a later PluginSet`() {
        val root = createTempDirectory("plugin-host-next-set")
        val installed = installData(root, "dev.fixture.next")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(installed.identity, PluginSelectionSource.EXTERNAL)
        val current = manager.buildPluginSet()
        manager.markReady(current.pluginSet)
        manager.setDisabled(setOf(installed.identity.pluginId))

        assertEquals(listOf(installed.identity.pluginId), current.pluginSet.plugins.map { it.installed.identity.pluginId })
        val next = manager.buildPluginSet()
        assertTrue(next.pluginSet.plugins.isEmpty())
        next.pluginSet.close()
        current.pluginSet.close()
    }

    private fun installData(root: java.nio.file.Path, id: String): InstalledPluginPackage {
        val archive = dataPluginArchive(root.resolve("$id.glplugin.zip"), id)
        return PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
    }
}
