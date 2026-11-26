package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.core.v2.BackendComponentModel
import com.ghostlock.plugin.core.v2.CustomExecutorComponentModel
import com.ghostlock.plugin.core.v2.PluginMetadataCodecV2
import com.ghostlock.plugin.core.v2.ProviderComponentModel
import com.ghostlock.plugin.core.v2.ToolComponentModel
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.dialect.Dialects
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PluginPackageFixturesTest {
    @Test
    fun validArchiveContainsAllFourRolesAndDeclaredFiles() {
        val fixture = PluginPackageFixtures.validFourRoleManifestArchive()
        val manifest = PluginMetadataCodecV2.decodeManifest(fixture.manifestJson)

        assertEquals(4, manifest.components.size)
        assertEquals(FixtureProofScope.METADATA_AND_ARCHIVE_SHAPE, fixture.proofScope)
        assertIs<BackendComponentModel>(manifest.components[0])
        assertIs<ProviderComponentModel>(manifest.components[1])
        assertIs<ToolComponentModel>(manifest.components[2])
        assertIs<CustomExecutorComponentModel>(manifest.components[3])
        assertEquals(fixture.entries.map { it.path }, fixture.archiveBytes().zipEntryNames())
        manifest.files.forEach { file ->
            val bytes = fixture.entries.single { it.path == file.path }.bytes()
            assertEquals(file.size, bytes.size.toLong())
            assertEquals(file.sha256, bytes.sha256())
        }
    }

    @Test
    fun parserStageInvalidFixturesFailClosed() {
        listOf(
            InvalidPackageCase.DUPLICATE_JSON_KEY,
            InvalidPackageCase.UNKNOWN_JSON_MEMBER,
            InvalidPackageCase.MISSING_PAYLOAD_FILE,
            InvalidPackageCase.DUPLICATE_FILE_DECLARATION,
            InvalidPackageCase.PROVIDER_CONTRACT_MISMATCH,
            InvalidPackageCase.WRONG_TARGET_ABI,
        ).forEach { invalidCase ->
            val fixture = PluginPackageFixtures.invalid(invalidCase)
            assertFailsWith<IllegalArgumentException>(invalidCase.name) {
                PluginMetadataCodecV2.decodeManifest(fixture.manifestJson)
            }
        }
    }

    @Test
    fun archiveAndContentInvalidFixturesRetainTheirExactDefect() {
        val wrongHash = PluginPackageFixtures.invalid(InvalidPackageCase.WRONG_FILE_HASH)
        val parsed = PluginMetadataCodecV2.decodeManifest(wrongHash.manifestJson)
        val first = parsed.files.first()
        val actual = wrongHash.entries.single { it.path == first.path }.bytes().sha256()
        assertNotEquals(first.sha256, actual)

        val duplicate = PluginPackageFixtures.invalid(InvalidPackageCase.DUPLICATE_ARCHIVE_ENTRY)
        assertEquals(2, duplicate.archiveBytes().zipEntryNames().count { it == "i18n/en.json" })

        val traversal = PluginPackageFixtures.invalid(InvalidPackageCase.PATH_TRAVERSAL_ENTRY)
        assertTrue("../escape" in traversal.archiveBytes().zipEntryNames())

        val undeclared = PluginPackageFixtures.invalid(InvalidPackageCase.UNDECLARED_ARCHIVE_ENTRY)
        assertTrue("data/undeclared.bin" in undeclared.archiveBytes().zipEntryNames())
        assertTrue("data/undeclared.bin" !in undeclared.manifestJson)
    }

    @Test
    fun fixtureByteArraysAreDefensiveCopies() {
        val fixture = PluginPackageFixtures.validFourRoleManifestArchive()
        val entry = fixture.entries.first()
        val first = entry.bytes()
        first.fill(0)
        assertNotEquals(first.toList(), entry.bytes().toList())
    }


    @Test
    fun approvedSchemaStrictParserAndSemanticValidatorUseTheSameFixtures() {
        val schemaPath = requireNotNull(System.getProperty("ghostlock.plugin.v2.schema.source"))
        val schema = SchemaRegistry.withDialect(Dialects.getDraft202012())
            .getSchema(File(schemaPath).readText(), InputFormat.JSON)
        val valid = PluginPackageFixtures.validFourRoleManifestArchive()
        assertTrue(schema.validate(valid.manifestJson, InputFormat.JSON).isEmpty())
        PluginMetadataCodecV2.decodeManifest(valid.manifestJson)

        val unknown = PluginPackageFixtures.invalid(InvalidPackageCase.UNKNOWN_JSON_MEMBER)
        assertTrue(schema.validate(unknown.manifestJson, InputFormat.JSON).isNotEmpty())
        assertFailsWith<IllegalArgumentException> { PluginMetadataCodecV2.decodeManifest(unknown.manifestJson) }

        val crossReference = PluginPackageFixtures.invalid(InvalidPackageCase.MISSING_PAYLOAD_FILE)
        assertTrue(schema.validate(crossReference.manifestJson, InputFormat.JSON).isEmpty())
        assertFailsWith<IllegalArgumentException> { PluginMetadataCodecV2.decodeManifest(crossReference.manifestJson) }
    }
}

private fun ByteArray.zipEntryNames(): List<String> {
    val names = ArrayList<String>()
    ZipInputStream(ByteArrayInputStream(this)).use { input ->
        while (true) {
            val entry = input.nextEntry ?: break
            names += entry.name
        }
    }
    return names
}

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
