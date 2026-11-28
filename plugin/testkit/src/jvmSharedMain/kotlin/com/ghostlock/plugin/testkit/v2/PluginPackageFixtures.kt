package com.ghostlock.plugin.testkit.v2

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

enum class FixtureRejectionStage {
    JSON,
    SEMANTIC,
    ADMISSION,
    ARCHIVE,
    CONTENT_HASH,
}

enum class FixtureProofScope {
    METADATA_AND_ARCHIVE_SHAPE,
}

enum class InvalidPackageCase(val rejectionStage: FixtureRejectionStage) {
    DUPLICATE_JSON_KEY(FixtureRejectionStage.JSON),
    UNKNOWN_JSON_MEMBER(FixtureRejectionStage.JSON),
    MISSING_CODE_ROOT(FixtureRejectionStage.SEMANTIC),
    DUPLICATE_FILE_DECLARATION(FixtureRejectionStage.SEMANTIC),
    BACKEND_SURFACE_MISMATCH(FixtureRejectionStage.SEMANTIC),
    OPERATION_SERVICE_SCOPE(FixtureRejectionStage.SEMANTIC),
    TYPED_RESOURCE_MISSING(FixtureRejectionStage.SEMANTIC),
    CONFIGURATION_TYPE_MISSING(FixtureRejectionStage.SEMANTIC),
    OPERATION_DESCRIPTOR_MISMATCH(FixtureRejectionStage.ADMISSION),
    DUPLICATE_OPERATION_DESCRIPTOR(FixtureRejectionStage.ADMISSION),
    WRONG_FILE_HASH(FixtureRejectionStage.CONTENT_HASH),
    DUPLICATE_ARCHIVE_ENTRY(FixtureRejectionStage.ARCHIVE),
    PATH_TRAVERSAL_ENTRY(FixtureRejectionStage.ARCHIVE),
    UNDECLARED_ARCHIVE_ENTRY(FixtureRejectionStage.ARCHIVE),
}

class FixtureArchiveEntry(
    val path: String,
    bytes: ByteArray,
) {
    private val content = bytes.copyOf()

    fun bytes(): ByteArray = content.copyOf()

    override fun equals(other: Any?): Boolean =
        other is FixtureArchiveEntry && path == other.path && content.contentEquals(other.content)

    override fun hashCode(): Int = 31 * path.hashCode() + content.contentHashCode()

    override fun toString(): String = "FixtureArchiveEntry(path=$path, size=${content.size})"
}

class PluginPackageFixture internal constructor(
    val manifestJson: String,
    entries: List<FixtureArchiveEntry>,
    val expectedRejectionStage: FixtureRejectionStage?,
) {
    val proofScope: FixtureProofScope = FixtureProofScope.METADATA_AND_ARCHIVE_SHAPE
    val entries: List<FixtureArchiveEntry> = Collections.unmodifiableList(ArrayList(entries))

    fun archiveBytes(): ByteArray = StoredZip.encode(entries)

    fun operationDescriptor(moduleId: String, resourcePath: String): ByteArray? {
        val codeRoot = when (moduleId) {
            "main" -> "runtime/main.jar"
            "provider" -> "runtime/provider.jar"
            "extractor" -> "runtime/extractor.jar"
            "custom" -> "runtime/custom.jar"
            else -> return null
        }
        val root = entries.singleOrNull { it.path == codeRoot } ?: return null
        return root.bytes().zipEntry(resourcePath)
    }
}

object PluginPackageFixtures {
    /** Valid for descriptor/schema/admission/archive shape; synthetic class bytes are not executable. */
    fun validModularManifestArchive(): PluginPackageFixture = createFixture()

    fun invalid(case: InvalidPackageCase): PluginPackageFixture {
        val valid = createFixture()
        val entries = ArrayList(valid.entries)
        var manifest = valid.manifestJson
        when (case) {
            InvalidPackageCase.DUPLICATE_JSON_KEY ->
                manifest = manifest.replaceFirst("\"major\":2", "\"major\":2,\"major\":2")
            InvalidPackageCase.UNKNOWN_JSON_MEMBER ->
                manifest = manifest.dropLast(1) + ",\"unexpected\":true}"
            InvalidPackageCase.MISSING_CODE_ROOT ->
                manifest = manifest.replaceFirst("runtime/main.jar", "runtime/missing.jar")
            InvalidPackageCase.DUPLICATE_FILE_DECLARATION -> {
                val entry = entries.first { it.path != "manifest.json" }
                val declaration = "{\"path\":\"${entry.path}\",\"sha256\":\"${entry.bytes().sha256()}\"}"
                manifest = manifest.replaceFirst("\"files\":[$declaration,", "\"files\":[$declaration,$declaration,")
            }
            InvalidPackageCase.BACKEND_SURFACE_MISMATCH ->
                manifest = manifest.replaceFirst(
                    "\"operationSurfaceIds\":[{\"pluginId\":\"dev.ghostlock.fixture\",\"localId\":\"attack\"}]",
                    "\"operationSurfaceIds\":[{\"pluginId\":\"dev.ghostlock.fixture\",\"localId\":\"missing\"}]",
                )
            InvalidPackageCase.OPERATION_SERVICE_SCOPE ->
                manifest = manifest.replaceFirst("\"scope\":\"RUN_SESSION\"", "\"scope\":\"PLUGIN\"")
            InvalidPackageCase.TYPED_RESOURCE_MISSING ->
                manifest = manifest.replaceFirst("\"resourceId\":\"profile\"", "\"resourceId\":\"missing\"")
            InvalidPackageCase.CONFIGURATION_TYPE_MISSING ->
                manifest = manifest.replaceFirst(
                    "\"configurationTypeId\":{\"ownerPluginId\":\"dev.ghostlock.fixture\",\"localId\":\"profile\"}",
                    "\"configurationTypeId\":{\"ownerPluginId\":\"dev.ghostlock.fixture\",\"localId\":\"missing\"}",
                )
            InvalidPackageCase.OPERATION_DESCRIPTOR_MISMATCH -> {
                val index = entries.indexOfFirst { it.path == "runtime/main.jar" }
                val descriptor = descriptorJson().replaceFirst(
                    "\"serviceInterface\":\"dev.ghostlock.fixture.AttackOperations\"",
                    "\"serviceInterface\":\"dev.ghostlock.fixture.OtherOperations\"",
                )
                entries[index] = FixtureArchiveEntry("runtime/main.jar", mainJar(descriptor))
                manifest = replaceFileHash(manifest, "runtime/main.jar", entries[index].bytes().sha256())
            }
            InvalidPackageCase.DUPLICATE_OPERATION_DESCRIPTOR -> {
                val index = entries.indexOfFirst { it.path == "runtime/main.jar" }
                entries[index] = FixtureArchiveEntry(
                    "runtime/main.jar",
                    mainJarWithDuplicateDescriptor(descriptorJson()),
                )
                manifest = replaceFileHash(manifest, "runtime/main.jar", entries[index].bytes().sha256())
            }
            InvalidPackageCase.WRONG_FILE_HASH -> {
                val entry = entries.first { it.path != "manifest.json" }
                manifest = manifest.replaceFirst(entry.bytes().sha256(), "00".repeat(32))
            }
            InvalidPackageCase.DUPLICATE_ARCHIVE_ENTRY -> {
                val duplicate = entries.first { it.path == "i18n/en.properties" }
                entries += FixtureArchiveEntry(duplicate.path, duplicate.bytes())
            }
            InvalidPackageCase.PATH_TRAVERSAL_ENTRY ->
                entries += FixtureArchiveEntry("../escape", byteArrayOf(1))
            InvalidPackageCase.UNDECLARED_ARCHIVE_ENTRY ->
                entries += FixtureArchiveEntry("data/undeclared.bin", byteArrayOf(1))
        }
        replaceManifest(entries, manifest)
        return PluginPackageFixture(manifest, entries, case.rejectionStage)
    }

    private fun createFixture(): PluginPackageFixture {
        val payloadEntries = listOf(
            FixtureArchiveEntry("runtime/main.jar", mainJar(descriptorJson())),
            FixtureArchiveEntry("runtime/provider.jar", classJar("Provider")),
            FixtureArchiveEntry("runtime/extractor.jar", classJar("Extractor")),
            FixtureArchiveEntry("runtime/custom.jar", classJar("Custom")),
            FixtureArchiveEntry("data/profile.json", "{}".encodeToByteArray()),
            FixtureArchiveEntry("data/kernel.ko", byteArrayOf(0x7f, 0x45, 0x4c, 0x46)),
            FixtureArchiveEntry("i18n/en.properties", "backend.name=Fixture\n".encodeToByteArray()),
        )
        val files = payloadEntries.joinToString(",") { entry ->
            "{\"path\":\"${entry.path}\",\"sha256\":\"${entry.bytes().sha256()}\"}"
        }
        val manifest = """
            {"format":{"major":2,"minor":0},"plugin":{"id":"dev.ghostlock.fixture","versionCode":1,"versionName":"Fixture"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[$files],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":["runtime/main.jar"],"extensionPoints":[{"id":"dev.ghostlock.fixture.provider","beanClass":"dev.ghostlock.fixture.ProviderBean","cardinality":"MANY"}],"extensions":[{"point":"ghostlock.backend","id":"backend","properties":{"uiFactoryClass":"dev.ghostlock.fixture.BackendUiFactory","operationSurfaceIds":[{"pluginId":"dev.ghostlock.fixture","localId":"attack"}],"primaryRunOperation":{"surfaceId":{"pluginId":"dev.ghostlock.fixture","localId":"attack"},"operationId":{"localId":"run"}}}},{"point":"ghostlock.operationSurface","id":"attack","properties":{"surfaceId":{"pluginId":"dev.ghostlock.fixture","localId":"attack"},"serviceInterface":"dev.ghostlock.fixture.AttackOperations","dispatcherClass":"dev.ghostlock.fixture.AttackDispatcher","requestEncoderClass":"dev.ghostlock.fixture.AttackRequestEncoder","descriptorResource":"$DESCRIPTOR_PATH"}},{"point":"ghostlock.configurationType","id":"profile","implementationClass":"dev.ghostlock.fixture.ProfileType","properties":{}}],"services":[{"interfaceClass":"dev.ghostlock.fixture.AttackOperations","implementationClass":"dev.ghostlock.fixture.AttackService","scope":"RUN_SESSION"}],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[{"namespace":"dev.ghostlock.fixture.messages","path":"i18n/en.properties"}]},"content":[{"id":"provider","loading":"OPTIONAL","dependencies":[{"pluginId":"dev.ghostlock.fixture","moduleId":"main","version":{"minVersionCode":1,"maxVersionCode":1}}],"codeRoots":["runtime/provider.jar"],"extensionPoints":[],"extensions":[{"point":"dev.ghostlock.fixture.provider","id":"physical","properties":{"uiFactoryClass":"dev.ghostlock.fixture.ProviderUi"}},{"point":"ghostlock.configurationResource","id":"defaultProfile","properties":{"configurationTypeId":{"ownerPluginId":"dev.ghostlock.fixture","localId":"profile"},"resourceId":"profile","displayNameKey":"profile.default"}},{"point":"ghostlock.artifactResource","id":"kernel","properties":{"kind":"kernel.ko","resourceId":"kernel","mediaType":"application/octet-stream","displayNameKey":"kernel.default"}}],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[{"id":"profile","path":"data/profile.json","mediaType":"application/json"},{"id":"kernel","path":"data/kernel.ko","mediaType":"application/octet-stream"}],"i18n":[]},{"id":"extractor","loading":"OPTIONAL","dependencies":[{"pluginId":"dev.ghostlock.fixture","moduleId":"main","version":{"minVersionCode":1}}],"codeRoots":["runtime/extractor.jar"],"extensionPoints":[],"extensions":[{"point":"ghostlock.preparationTool","id":"extract","properties":{"entryClass":"dev.ghostlock.fixture.ExtractorEntry","requestClass":"dev.ghostlock.fixture.ExtractorRequest"}},{"point":"ghostlock.extractor","id":"extractor","properties":{"catalogClass":"dev.ghostlock.fixture.ExtractorCatalog","preparationToolExtensionId":"extract","operationSurfaceId":{"pluginId":"dev.ghostlock.fixture","localId":"attack"}}}],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},{"id":"custom","loading":"OPTIONAL","dependencies":[{"pluginId":"dev.ghostlock.fixture","moduleId":"main","version":{"minVersionCode":1}}],"codeRoots":["runtime/custom.jar"],"extensionPoints":[],"extensions":[{"point":"ghostlock.customExecutor","id":"custom","properties":{"uiFactoryClass":"dev.ghostlock.fixture.CustomUiFactory","runtimeEntryClass":"dev.ghostlock.fixture.CustomRuntime"}}],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]}]}
        """.trimIndent()
        val entries = ArrayList<FixtureArchiveEntry>(payloadEntries.size + 1)
        entries += FixtureArchiveEntry("manifest.json", manifest.encodeToByteArray())
        entries += payloadEntries
        return PluginPackageFixture(manifest, entries, null)
    }

    private fun descriptorJson(): String =
        """{"id":{"pluginId":"dev.ghostlock.fixture","localId":"attack"},"displayNameKey":"attack.surface","serviceInterface":"dev.ghostlock.fixture.AttackOperations","operations":[{"id":"run","displayNameKey":"attack.run","domains":["HOST"],"requestType":{"kind":"PLUGIN_DTO","type":{"pluginId":"dev.ghostlock.fixture","moduleId":"main","className":"dev.ghostlock.fixture.RunRequest"},"nullable":false},"successValueType":{"kind":"PLUGIN_DTO","type":{"pluginId":"dev.ghostlock.fixture","moduleId":"main","className":"dev.ghostlock.fixture.AttackResult"},"nullable":false}}]}"""

    private fun mainJar(descriptor: String): ByteArray = StoredZip.encode(
        listOf(
            FixtureArchiveEntry(DESCRIPTOR_PATH, descriptor.encodeToByteArray()),
            FixtureArchiveEntry("dev/ghostlock/fixture/Fake.class", byteArrayOf(0xCA.toByte(), 0xFE.toByte())),
        ),
    )

    private fun mainJarWithDuplicateDescriptor(descriptor: String): ByteArray = StoredZip.encode(
        listOf(
            FixtureArchiveEntry(DESCRIPTOR_PATH, descriptor.encodeToByteArray()),
            FixtureArchiveEntry(
                DESCRIPTOR_PATH,
                descriptor.replaceFirst("\"displayNameKey\":\"attack.surface\"", "\"displayNameKey\":\"other.surface\"")
                    .encodeToByteArray(),
            ),
        ),
    )

    private fun classJar(name: String): ByteArray = StoredZip.encode(
        listOf(FixtureArchiveEntry("dev/ghostlock/fixture/$name.class", byteArrayOf(1, 2, 3))),
    )

    private fun replaceFileHash(manifest: String, path: String, hash: String): String {
        val marker = "{\"path\":\"$path\",\"sha256\":\""
        val start = manifest.indexOf(marker)
        check(start >= 0)
        val hashStart = start + marker.length
        return manifest.replaceRange(hashStart, hashStart + 64, hash)
    }

    private fun replaceManifest(entries: MutableList<FixtureArchiveEntry>, manifest: String) {
        val index = entries.indexOfFirst { it.path == "manifest.json" }
        check(index >= 0)
        entries[index] = FixtureArchiveEntry("manifest.json", manifest.encodeToByteArray())
    }

    private const val DESCRIPTOR_PATH =
        "META-INF/ghostlock/operation-descriptors/dev.ghostlock.fixture_main_attack.json"
}

private object StoredZip {
    fun encode(entries: List<FixtureArchiveEntry>): ByteArray {
        val output = ByteArrayOutputStream()
        val central = ArrayList<CentralEntry>(entries.size)
        entries.forEach { entry ->
            val name = entry.path.encodeToByteArray()
            val bytes = entry.bytes()
            val crc = CRC32().apply { update(bytes) }.value
            val offset = output.size()
            output.littleInt(0x04034b50)
            output.littleShort(20)
            output.littleShort(0x0800)
            output.littleShort(0)
            output.littleShort(0)
            output.littleShort(0)
            output.littleInt(crc)
            output.littleInt(bytes.size.toLong())
            output.littleInt(bytes.size.toLong())
            output.littleShort(name.size)
            output.littleShort(0)
            output.write(name)
            output.write(bytes)
            central += CentralEntry(name, bytes.size, crc, offset)
        }
        val centralOffset = output.size()
        central.forEach { entry ->
            output.littleInt(0x02014b50)
            output.littleShort(20)
            output.littleShort(20)
            output.littleShort(0x0800)
            output.littleShort(0)
            output.littleShort(0)
            output.littleShort(0)
            output.littleInt(entry.crc)
            output.littleInt(entry.size.toLong())
            output.littleInt(entry.size.toLong())
            output.littleShort(entry.name.size)
            output.littleShort(0)
            output.littleShort(0)
            output.littleShort(0)
            output.littleShort(0)
            output.littleInt(0)
            output.littleInt(entry.offset.toLong())
            output.write(entry.name)
        }
        val centralSize = output.size() - centralOffset
        output.littleInt(0x06054b50)
        output.littleShort(0)
        output.littleShort(0)
        output.littleShort(central.size)
        output.littleShort(central.size)
        output.littleInt(centralSize.toLong())
        output.littleInt(centralOffset.toLong())
        output.littleShort(0)
        return output.toByteArray()
    }

    private data class CentralEntry(
        val name: ByteArray,
        val size: Int,
        val crc: Long,
        val offset: Int,
    )
}

private fun ByteArray.zipEntry(path: String): ByteArray? {
    ZipInputStream(ByteArrayInputStream(this)).use { input ->
        while (true) {
            val entry = input.nextEntry ?: return null
            if (entry.name == path) return input.readBytes()
        }
    }
}

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun ByteArrayOutputStream.littleShort(value: Int) {
    write(value and 0xff)
    write(value ushr 8 and 0xff)
}

private fun ByteArrayOutputStream.littleInt(value: Long) {
    write((value and 0xff).toInt())
    write((value ushr 8 and 0xff).toInt())
    write((value ushr 16 and 0xff).toInt())
    write((value ushr 24 and 0xff).toInt())
}
