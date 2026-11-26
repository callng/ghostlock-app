package com.ghostlock.plugin.testkit.v2

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.zip.CRC32

enum class FixtureRejectionStage {
    JSON,
    SEMANTIC,
    ARCHIVE,
    CONTENT_HASH,
}

enum class FixtureProofScope {
    METADATA_AND_ARCHIVE_SHAPE,
}

enum class InvalidPackageCase(val rejectionStage: FixtureRejectionStage) {
    DUPLICATE_JSON_KEY(FixtureRejectionStage.JSON),
    UNKNOWN_JSON_MEMBER(FixtureRejectionStage.JSON),
    MISSING_PAYLOAD_FILE(FixtureRejectionStage.SEMANTIC),
    DUPLICATE_FILE_DECLARATION(FixtureRejectionStage.SEMANTIC),
    PROVIDER_CONTRACT_MISMATCH(FixtureRejectionStage.SEMANTIC),
    WRONG_TARGET_ABI(FixtureRejectionStage.SEMANTIC),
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
}

object PluginPackageFixtures {
    /** Valid for manifest/schema/archive-shape checks; synthetic payload bytes are not executable DEX. */
    fun validFourRoleManifestArchive(): PluginPackageFixture = createFixture()

    fun invalid(case: InvalidPackageCase): PluginPackageFixture {
        val valid = createFixture()
        val entries = ArrayList(valid.entries)
        var manifest = valid.manifestJson
        when (case) {
            InvalidPackageCase.DUPLICATE_JSON_KEY ->
                manifest = manifest.replaceFirst("\"major\":2", "\"major\":2,\"major\":2")
            InvalidPackageCase.UNKNOWN_JSON_MEMBER ->
                manifest = manifest.dropLast(1) + ",\"unexpected\":true}"
            InvalidPackageCase.MISSING_PAYLOAD_FILE ->
                manifest = manifest.replaceFirst(
                    "\"code\":[\"ui/classes.dex\"]",
                    "\"code\":[\"ui/missing.dex\"]",
                )
            InvalidPackageCase.DUPLICATE_FILE_DECLARATION -> {
                val entry = entries.first { it.path != "manifest.json" }
                val bytes = entry.bytes()
                val firstFile =
                    "{\"path\":\"${entry.path}\",\"sha256\":\"${bytes.sha256()}\",\"size\":${bytes.size}}"
                manifest = manifest.replaceFirst("\"files\":[$firstFile,", "\"files\":[$firstFile,$firstFile,")
            }
            InvalidPackageCase.PROVIDER_CONTRACT_MISMATCH ->
                manifest = manifest.replaceFirst(
                    "\"staticExports\":[{\"id\":\"physical\",\"contractId\":\"ghostlock.physical\"",
                    "\"staticExports\":[{\"id\":\"physical\",\"contractId\":\"ghostlock.other\"",
                )
            InvalidPackageCase.WRONG_TARGET_ABI ->
                manifest = manifest.replaceFirst("\"abi\":\"arm64-v8a\"", "\"abi\":\"x86\"")
            InvalidPackageCase.WRONG_FILE_HASH -> {
                val firstHash = entries.first { it.path != "manifest.json" }.bytes().sha256()
                manifest = manifest.replaceFirst(firstHash, "00".repeat(32))
            }
            InvalidPackageCase.DUPLICATE_ARCHIVE_ENTRY -> {
                val duplicate = entries.first { it.path == "i18n/en.json" }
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
            FixtureArchiveEntry("ui/classes.dex", "ui-fixture".encodeToByteArray()),
            FixtureArchiveEntry("runtime/classes.dex", "runtime-fixture".encodeToByteArray()),
            FixtureArchiveEntry("data/profile.json", "{}".encodeToByteArray()),
            FixtureArchiveEntry("i18n/en.json", "{}".encodeToByteArray()),
        )
        val files = payloadEntries.joinToString(",") { entry ->
            val bytes = entry.bytes()
            "{\"path\":\"${entry.path}\",\"sha256\":\"${bytes.sha256()}\",\"size\":${bytes.size}}"
        }
        val manifest = """
            {"format":{"major":2,"minor":0},"package":{"publisherId":"dev.ghostlock","packageId":"testkit-four-role","versionCode":1,"versionName":"Testkit","variant":"android-arm64"},"target":{"platform":"ANDROID","architecture":"ARM64","abi":"arm64-v8a","minimumPlatformVersion":31,"dataOnly":false},"api":{"runtime":{"major":2,"builtAgainstMinor":0,"minimumHostMinor":0},"ui":{"major":2,"builtAgainstMinor":0,"minimumHostMinor":0}},"files":[$files],"payloads":{"ui":{"code":["ui/classes.dex"]},"runtime":{"code":["runtime/classes.dex"],"nativeLibraries":[]}},"resources":[{"id":"profile","kind":"DOCUMENT","path":"data/profile.json","schemaId":"ghostlock.profile","schemaVersion":{"major":1,"minor":0},"executable":false}],"i18n":{"namespace":"dev.ghostlock.testkit-four-role","defaultLocale":"en","bundles":[{"locale":"en","path":"i18n/en.json"}]},"components":[{"kind":"BACKEND","id":"backend","uiEntryClass":"dev.ghostlock.BackendUi","runtimeEntryClass":"dev.ghostlock.BackendRuntime","resources":[],"dependencies":[],"exports":[],"hostOperations":[],"backendKey":"ghostlock.backend","selectionPolicy":"SELECTABLE","executionDomains":["APP"],"abortPolicy":"COOPERATIVE","providerSlots":[{"id":"physical","required":true,"contractId":"ghostlock.physical","contractVersion":{"major":1,"minMinor":0,"maxMinor":0}}]},{"kind":"BACKEND_PROVIDER","id":"provider","uiEntryClass":"dev.ghostlock.ProviderUi","runtimeEntryClass":"dev.ghostlock.ProviderRuntime","resources":["profile"],"dependencies":[],"exports":[],"staticExports":[{"id":"physical","contractId":"ghostlock.physical","contractVersion":{"major":1,"minor":0},"outputs":[{"outputId":"profile","resourceId":"profile"}]}],"hostOperations":[],"providerBinding":{"parent":{"publisherId":"dev.ghostlock","packageId":"testkit-four-role","componentId":"backend"},"slotId":"physical","contractId":"ghostlock.physical","contractVersion":{"major":1,"minor":0},"physicalStaticExportId":"physical"},"jobs":[]},{"kind":"TOOL","id":"extractor","resources":[],"dependencies":[],"exports":[],"staticExports":[],"hostOperations":[],"jobs":[{"id":"extract","entryClass":"dev.ghostlock.ExtractorJob","inputs":[],"outputs":[{"id":"document","kind":"DOCUMENT","schemaId":"ghostlock.profile","schemaVersion":{"major":1,"minor":0}}]}]},{"kind":"CUSTOM_EXECUTOR","id":"custom","uiEntryClass":"dev.ghostlock.CustomUi","runtimeEntryClass":"dev.ghostlock.CustomRuntime","resources":[],"dependencies":[],"exports":[],"hostOperations":[],"languages":["lua"],"webUiSupport":true}]}
        """.trimIndent()
        val entries = ArrayList<FixtureArchiveEntry>(payloadEntries.size + 1)
        entries += FixtureArchiveEntry("manifest.json", manifest.encodeToByteArray())
        entries += payloadEntries
        return PluginPackageFixture(manifest, entries, null)
    }

    private fun replaceManifest(entries: MutableList<FixtureArchiveEntry>, manifest: String) {
        val index = entries.indexOfFirst { it.path == "manifest.json" }
        check(index >= 0)
        entries[index] = FixtureArchiveEntry("manifest.json", manifest.encodeToByteArray())
    }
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

    private data class CentralEntry(val name: ByteArray, val size: Int, val crc: Long, val offset: Int)
}

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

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
