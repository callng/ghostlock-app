package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking

class PluginDataRuntimeTest {
    @Test
    fun `package user and artifact data share one persistent catalog`() = runBlocking {
        val fixture = openFixture("data-round-trip")
        val data = fixture.runtime.openDataRuntime(MemoryDataIo("script".encodeToByteArray()))
        val type = fixture.profileType()

        val packageRecord = data.configurations.observe(type).first().single()
        assertIs<ConfigurationOrigin.Package>(packageRecord.origin)
        assertEquals(4, fixture.cpu(data.configurations.load(packageRecord.ref)))

        val saved = data.configurations.save(type, fixture.profile(7), "user profile")
        assertEquals(7, fixture.cpu(data.configurations.load(saved)))
        val key = ConfigurationSelectionKey(
            StableExtensionRef(H2_PLUGIN_ID, "main", "ghostlock.backend", "backend"),
            "primary",
        )
        assertIs<SelectResult.Selected>(data.configurations.select(key, 0, saved))
        assertIs<DeleteResult.Conflict>(data.configurations.delete(saved))
        assertIs<SelectResult.Selected>(data.configurations.select(key, 1, null))
        assertIs<DeleteResult.Deleted>(data.configurations.delete(saved))

        val packageArtifact = data.artifacts.observe("kernel.ko").first().single()
        assertIs<ArtifactOrigin.Package>(packageArtifact.origin)
        assertEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46).toList(), data.artifacts.open(packageArtifact.ref).use(::readAll).toList())
        val imported = assertNotNull(data.artifacts.import("script"))
        val snapshot = data.artifacts.snapshot(imported)
        assertIs<ArtifactDeleteResult.Deleted>(data.artifacts.delete(imported))
        assertFailsWith<IllegalArgumentException> { data.artifacts.open(imported) }
        assertFailsWith<PluginDataBusyException> { data.close() }
        assertEquals("script", snapshot.source.open().use(::readAll).decodeToString())
        snapshot.close()

        data.close()
        fixture.runtime.close()

        val reopened = requireNotNull(fixture.manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        val reopenedData = reopened.openDataRuntime(MemoryDataIo(ByteArray(0)))
        assertTrue(reopenedData.artifacts.observe("script").first().none { it.ref == imported })
        reopenedData.close()
        reopened.close()
    }

    @Test
    fun `runtime owns at most one data runtime and parent close refuses active child`() {
        val fixture = openFixture("data-owner")
        val data = fixture.runtime.openDataRuntime(MemoryDataIo(ByteArray(0)))
        assertFailsWith<IllegalStateException> { fixture.runtime.openDataRuntime(MemoryDataIo(ByteArray(0))) }
        assertFailsWith<PluginUiBusyException> { fixture.runtime.close() }
        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `UI Host rejects a data runtime owned by another plugin runtime`() {
        val first = openFixture("data-owner-first")
        val second = openFixture("data-owner-second")
        val firstData = first.runtime.openDataRuntime(MemoryDataIo(ByteArray(0)))
        val secondData = second.runtime.openDataRuntime(MemoryDataIo(ByteArray(0)))

        assertFailsWith<IllegalArgumentException> {
            second.runtime.openUiHost(firstData, DataNavigation)
        }
        val host = second.runtime.openUiHost(secondData, DataNavigation)
        host.close()
        secondData.close()
        second.runtime.close()
        firstData.close()
        first.runtime.close()
    }

    @Test
    fun `data runtime rejects an intermediate symlink`() {
        val root = createTempDirectory("data-symlink")
        val archive = h2FixtureArchive(root)
        val manager = PluginManager(root, DESKTOP_HOST_FOR_DATA)
        manager.installExternal(archive.archive)
        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        val dataRoot = root.resolve("plugin-state/plugin-data-v2")
        Files.createDirectories(dataRoot)
        Files.createSymbolicLink(dataRoot.resolve("objects"), createTempDirectory("data-outside"))

        assertFailsWith<IllegalArgumentException> {
            runtime.openDataRuntime(MemoryDataIo(ByteArray(0)))
        }
        runtime.close()
    }

    @Test
    fun `required configuration type id must match its manifest contribution`() {
        val root = createTempDirectory("data-type-id")
        val archive = h2FixtureArchive(root, wrongConfigurationTypeId = true)
        val manager = PluginManager(root, DESKTOP_HOST_FOR_DATA)
        manager.installExternal(archive.archive)
        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)

        assertFailsWith<IllegalArgumentException> {
            runtime.openDataRuntime(MemoryDataIo(ByteArray(0)))
        }
        runtime.close()
    }

    @Test
    fun `configuration exchange uses exact plugin implementations and publishes only success`() = runBlocking {
        val fixture = openFixture("data-exchange")
        val io = MemoryDataIo("9".encodeToByteArray())
        val data = fixture.runtime.openDataRuntime(io)
        val type = fixture.profileType()
        val entries = data.configurations.exchanges(type.id)
        val importer = entries.single { it.direction == ConfigurationExchangeDirection.IMPORT }.extension
        val exporter = entries.single { it.direction == ConfigurationExchangeDirection.EXPORT }.extension

        val imported = assertIs<ConfigurationImportOutcome.Imported<Any>>(
            data.configurations.import(type, importer),
        ).ref
        assertEquals(9, fixture.cpu(data.configurations.load(imported)))
        assertIs<ExportResult.Success>(data.configurations.export(imported, exporter))
        assertEquals("9", io.exports.single().decodeToString())

        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `concurrent observers share one flow and selection loser gets revision conflict`() = runBlocking {
        val fixture = openFixture("data-concurrency")
        val data = fixture.runtime.openDataRuntime(MemoryDataIo(ByteArray(0)))
        val type = fixture.profileType()
        val flows = (1..32).map {
            async(Dispatchers.Default) { data.configurations.observe(type) }
        }.awaitAll()
        assertTrue(flows.all { it === flows.first() })

        val ref = data.configurations.save(type, fixture.profile(3), "selected")
        val key = ConfigurationSelectionKey(
            StableExtensionRef(H2_PLUGIN_ID, "main", "ghostlock.backend", "backend"),
            "profile",
        )
        val results = listOf(
            async(Dispatchers.Default) { data.configurations.select(key, 0, ref) },
            async(Dispatchers.Default) { data.configurations.select(key, 0, ref) },
        ).awaitAll()
        assertEquals(1, results.count { it is SelectResult.Selected })
        assertEquals(1, results.count { it is SelectResult.RevisionConflict })

        data.close()
        fixture.runtime.close()
    }

    @Test
    fun `corrupt commit is quarantined without hiding later independent commit`() {
        val root = createTempDirectory("data-catalog-corrupt")
        val catalog = PluginDataCatalog(root, {}, {})
        catalog.createArtifact(StoredArtifact("one", "raw", "11".repeat(32), "one", "application/octet-stream", "import"))
        catalog.createArtifact(StoredArtifact("two", "raw", "22".repeat(32), "two", "application/octet-stream", "import"))
        val commits = Files.list(root.resolve("catalog/commits")).use { it.sorted().toList() }
        val source = Files.readString(commits.first())
        Files.writeString(
            commits.first(),
            source.replaceFirst(Regex("\"selfDigest\":\"[0-9a-f]{64}\""), "\"selfDigest\":\"${"00".repeat(32)}\""),
        )

        val replayed = PluginDataCatalog(root, {}, {})
        assertEquals(setOf("two"), replayed.artifactSnapshot().keys)
        assertEquals(1, Files.list(root.resolve("quarantine")).use { it.count() })
    }

    private fun openFixture(prefix: String): DataFixture {
        val root = createTempDirectory(prefix)
        val archive = h2FixtureArchive(root)
        val manager = PluginManager(root, DESKTOP_HOST_FOR_DATA)
        manager.installExternal(archive.archive)
        val runtime = requireNotNull(manager.buildRuntime(JvmModuleClassLoaderFactory(), h2Environment()).runtime)
        manager.markReady(runtime.pluginSet)
        return DataFixture(manager, runtime)
    }
}

private data class DataFixture(val manager: PluginManager, val runtime: PluginRuntimeSet) {
    @Suppress("UNCHECKED_CAST")
    fun profileType(): ConfigurationType<Any> {
        val type = runtime.modules.loader(H2_PLUGIN_ID, "main").loadClass("dev.ghostlock.h2fixture.ProfileType")
        return type.getConstructor(PluginContext::class.java)
            .newInstance(runtime.pluginContext(H2_PLUGIN_ID, "main")) as ConfigurationType<Any>
    }

    fun profile(cpu: Int): Any = runtime.modules.loader(H2_PLUGIN_ID, "main")
        .loadClass("dev.ghostlock.h2fixture.Profile").getConstructor(Int::class.javaPrimitiveType).newInstance(cpu)

    fun cpu(profile: Any): Int = profile.javaClass.getMethod("getCpu").invoke(profile) as Int
}

private class MemoryDataIo(private val input: ByteArray) : PluginDataIo {
    val exports = ArrayList<ByteArray>()

    override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader = ByteArrayReader(input)

    override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter = object : ArtifactWriter {
        private val output = ByteArrayOutputStream()
        private var finished = false
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            check(!finished)
            output.write(buffer, offset, length)
        }
        override fun finish(): Long {
            check(!finished)
            finished = true
            exports += output.toByteArray()
            return output.size().toLong()
        }
        override fun close() = Unit
    }
}

private object DataNavigation : com.ghostlock.plugin.ui.v2.PluginNavigation {
    override fun open(route: String) = Unit
    override fun back(): Boolean = false
}

private class ByteArrayReader(bytes: ByteArray) : ArtifactReader {
    private val input = bytes.inputStream()
    override val size = bytes.size.toLong()
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
    override fun close() = input.close()
}

private fun readAll(reader: ArtifactReader): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(64)
    while (true) {
        val count = reader.read(buffer, 0, buffer.size)
        if (count < 0) return output.toByteArray()
        output.write(buffer, 0, count)
    }
}

private val DESKTOP_HOST_FOR_DATA = HostCompatibility(
    platform = com.ghostlock.plugin.core.v2.PlatformModel.DESKTOP_LINUX,
    architecture = com.ghostlock.plugin.core.v2.ArchitectureModel.X86_64,
    platformVersion = null,
    hostApiMajor = 2,
    hostApiMinor = 0,
)
