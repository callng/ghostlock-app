package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.core.v2.BackendExtensionBeanModel
import com.ghostlock.plugin.core.v2.ArtifactResourceBeanModel
import com.ghostlock.plugin.core.v2.ConfigurationResourceBeanModel
import com.ghostlock.plugin.core.v2.CustomExecutorBeanModel
import com.ghostlock.plugin.core.v2.ExtractorBeanModel
import com.ghostlock.plugin.core.v2.ModuleLoadingModel
import com.ghostlock.plugin.core.v2.OperationSurfaceBeanModel
import com.ghostlock.plugin.core.v2.PluginMetadataCodecV2
import com.ghostlock.plugin.core.v2.PreparationToolBeanModel
import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.dialect.Dialects
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PluginPackageFixturesTest {
    @Test
    fun validArchiveContainsModularDescriptorAndDeclaredFiles() {
        val fixture = PluginPackageFixtures.validModularManifestArchive()
        val admitted = PluginMetadataCodecV2.admitManifest(
            fixture.manifestJson,
            fixture::operationDescriptor,
        )
        val manifest = admitted.manifest

        assertEquals(4, manifest.modules.size)
        assertEquals(ModuleLoadingModel.REQUIRED, manifest.main.loading)
        assertTrue(manifest.content.all { it.loading == ModuleLoadingModel.OPTIONAL })
        assertEquals(FixtureProofScope.METADATA_AND_ARCHIVE_SHAPE, fixture.proofScope)
        assertIs<BackendExtensionBeanModel>(manifest.main.extensions[0].coreProperties)
        assertIs<OperationSurfaceBeanModel>(manifest.main.extensions[1].coreProperties)
        assertIs<ConfigurationResourceBeanModel>(manifest.content[0].extensions[1].coreProperties)
        assertIs<ArtifactResourceBeanModel>(manifest.content[0].extensions[2].coreProperties)
        assertIs<PreparationToolBeanModel>(manifest.content[1].extensions[0].coreProperties)
        assertIs<ExtractorBeanModel>(manifest.content[1].extensions[1].coreProperties)
        assertIs<CustomExecutorBeanModel>(manifest.content[2].extensions.single().coreProperties)
        assertEquals("run", admitted.operationSurfaces.single().operations.single().id)
        assertEquals(fixture.entries.map { it.path }, fixture.archiveBytes().zipEntryNames())
        manifest.files.forEach { file ->
            val bytes = fixture.entries.single { it.path == file.path }.bytes()
            assertEquals(file.sha256, bytes.sha256())
        }
    }

    @Test
    fun parserAndSemanticInvalidFixturesFailClosed() {
        listOf(
            InvalidPackageCase.DUPLICATE_JSON_KEY,
            InvalidPackageCase.UNKNOWN_JSON_MEMBER,
            InvalidPackageCase.MISSING_CODE_ROOT,
            InvalidPackageCase.DUPLICATE_FILE_DECLARATION,
            InvalidPackageCase.BACKEND_SURFACE_MISMATCH,
            InvalidPackageCase.OPERATION_SERVICE_SCOPE,
            InvalidPackageCase.TYPED_RESOURCE_MISSING,
            InvalidPackageCase.CONFIGURATION_TYPE_MISSING,
        ).forEach { invalidCase ->
            val fixture = PluginPackageFixtures.invalid(invalidCase)
            assertFailsWith<IllegalArgumentException>(invalidCase.name) {
                PluginMetadataCodecV2.decodeManifest(fixture.manifestJson)
            }
        }
    }

    @Test
    fun descriptorAdmissionRejectsGeneratedDeclarationDrift() {
        val fixture = PluginPackageFixtures.invalid(InvalidPackageCase.OPERATION_DESCRIPTOR_MISMATCH)

        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.admitManifest(
                fixture.manifestJson,
                fixture::operationDescriptor,
            )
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
        assertEquals(2, duplicate.archiveBytes().zipEntryNames().count { it == "i18n/en.properties" })

        val traversal = PluginPackageFixtures.invalid(InvalidPackageCase.PATH_TRAVERSAL_ENTRY)
        assertTrue("../escape" in traversal.archiveBytes().zipEntryNames())

        val undeclared = PluginPackageFixtures.invalid(InvalidPackageCase.UNDECLARED_ARCHIVE_ENTRY)
        assertTrue("data/undeclared.bin" in undeclared.archiveBytes().zipEntryNames())
        assertTrue("data/undeclared.bin" !in undeclared.manifestJson)
    }

    @Test
    fun fixtureByteArraysAreDefensiveCopies() {
        val fixture = PluginPackageFixtures.validModularManifestArchive()
        val entry = fixture.entries.first()
        val first = entry.bytes()
        first.fill(0)
        assertNotEquals(first.toList(), entry.bytes().toList())
    }

    @Test
    fun canonicalSchemaStrictParserAndSemanticValidatorUseTheSameFixtures() {
        val schemaPath = requireNotNull(System.getProperty("ghostlock.plugin.v2.schema.source"))
        val schema = SchemaRegistry.withDialect(Dialects.getDraft202012())
            .getSchema(File(schemaPath).readText(), InputFormat.JSON)
        val valid = PluginPackageFixtures.validModularManifestArchive()
        assertTrue(schema.validate(valid.manifestJson, InputFormat.JSON).isEmpty())
        PluginMetadataCodecV2.admitManifest(valid.manifestJson, valid::operationDescriptor)

        val unknown = PluginPackageFixtures.invalid(InvalidPackageCase.UNKNOWN_JSON_MEMBER)
        assertTrue(schema.validate(unknown.manifestJson, InputFormat.JSON).isNotEmpty())
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(unknown.manifestJson)
        }

        val crossReference = PluginPackageFixtures.invalid(InvalidPackageCase.MISSING_CODE_ROOT)
        assertTrue(schema.validate(crossReference.manifestJson, InputFormat.JSON).isEmpty())
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(crossReference.manifestJson)
        }

        val unsupportedNativePlatform = valid.manifestJson
            .replaceFirst(
                "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARM64\",\"minimumPlatformVersion\":31}",
                "\"target\":{\"platform\":\"DESKTOP_MACOS\",\"architecture\":\"X86_64\"}",
            )
            .replaceFirst(
                "\"nativeLibraries\":[],\"resources\":[],\"i18n\":[{\"namespace\":\"dev.ghostlock.fixture.messages\",\"path\":\"i18n/en.properties\"}]",
                "\"nativeLibraries\":[{\"logicalName\":\"fixture\",\"path\":\"i18n/en.properties\",\"platform\":\"DESKTOP_MACOS\",\"architecture\":\"X86_64\"}],\"resources\":[],\"i18n\":[]",
            )
        assertTrue(schema.validate(unsupportedNativePlatform, InputFormat.JSON).isNotEmpty())
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(unsupportedNativePlatform)
        }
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
    MessageDigest.getInstance("SHA-256").digest(this)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
