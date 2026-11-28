package com.ghostlock.plugin.core.v2

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class PluginMetadataCodecV2Test {
    @Test
    fun `JCS and semantic root match approved vectors`() {
        val vectors = listOf(
            """{"a":"é\n","b":"/","n":9007199254740991}""" to
                "11086213d42d89629b66859ac995381c363581e5b44af917d33979e83176bc62",
            """{"A":"\u0000","a":"😀","z":0}""" to
                "241114d9ce18bea7e68b68b364d350276e84f243a0d402ae317711afb28f51d7",
        )

        vectors.forEach { (source, expectedRoot) ->
            assertEquals(source, PluginMetadataCodecV2.canonicalizeJson(source))
            assertEquals(expectedRoot, PluginMetadataCodecV2.semanticRootOfJson(source))
        }
    }

    @Test
    fun `strict parser rejects duplicate unknown fractional non NFC and unsafe paths`() {
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(
                validManifest().replaceFirst("\"major\":2", "\"major\":2,\"major\":2"),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(validManifest().dropLast(1) + ",\"extra\":0}")
        }
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(
                validManifest().replaceFirst("\"versionCode\":1", "\"versionCode\":1.0"),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(validManifest().replace("Example", "e\u0301"))
        }
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(
                validManifest().replace("runtime/plugin.jar", "runtime/../plugin.jar"),
            )
        }
    }

    @Test
    fun `descriptor modules and core beans decode into exact models`() {
        val manifest = PluginMetadataCodecV2.decodeManifest(validManifest())

        assertEquals("dev.example", manifest.plugin.id)
        assertEquals(ModuleLoadingModel.REQUIRED, manifest.main.loading)
        assertEquals(ModuleLoadingModel.OPTIONAL, manifest.content.single().loading)
        assertIs<BackendExtensionBeanModel>(manifest.main.extensions[0].coreProperties)
        assertIs<OperationSurfaceBeanModel>(manifest.main.extensions[1].coreProperties)
        assertEquals(ServiceScopeModel.RUN_SESSION, manifest.main.services.single().scope)
        assertEquals("dev.example.provider", manifest.content.single().extensionPoints.single().id)
    }

    @Test
    fun `typed package resources decode and require same module resource`() {
        val manifest = PluginMetadataCodecV2.decodeManifest(typedResourceManifest())

        assertIs<ConfigurationTypeBeanModel>(manifest.main.extensions[2].coreProperties)
        assertIs<ConfigurationResourceBeanModel>(manifest.content.single().extensions[0].coreProperties)
        assertIs<ArtifactResourceBeanModel>(manifest.content.single().extensions[1].coreProperties)

        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(
                typedResourceManifest().replaceFirst("\"resourceId\":\"profile\"", "\"resourceId\":\"missing\""),
            )
        }

        val resourceInAnotherModule = typedResourceManifest()
            .replaceFirst(artifactResourceExtension(), "")
            .replaceFirst("\"resourceId\":\"profile\"", "\"resourceId\":\"mainProfile\"")
            .replaceFirst(
                "\"resources\":[],\"i18n\":[{\"namespace\":\"dev.example.messages\"",
                "\"resources\":[{\"id\":\"mainProfile\",\"path\":\"data/profile.json\",\"mediaType\":\"application/json\"}],\"i18n\":[{\"namespace\":\"dev.example.messages\"",
            )
            .replaceFirst(
                "\"resources\":[{\"id\":\"profile\",\"path\":\"data/profile.json\",\"mediaType\":\"application/json\"}]",
                "\"resources\":[]",
            )
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(resourceInAnotherModule)
        }

        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(typeInInvisibleModuleManifest())
        }

        val externalType = typedResourceManifest().replaceFirst(
            "\"ownerPluginId\":\"dev.example\",\"localId\":\"profile\"",
            "\"ownerPluginId\":\"dev.external\",\"localId\":\"profile\"",
        )
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.decodeManifest(externalType)
        }

        val visibleExternalType = externalType.replaceFirst(
            "{\"pluginId\":\"dev.example\",\"moduleId\":\"main\",\"version\":{\"minVersionCode\":1,\"maxVersionCode\":1}}",
            "{\"pluginId\":\"dev.example\",\"moduleId\":\"main\",\"version\":{\"minVersionCode\":1,\"maxVersionCode\":1}},{\"pluginId\":\"dev.external\",\"version\":{\"minVersionCode\":1}}",
        )
        PluginMetadataCodecV2.decodeManifest(visibleExternalType)
    }

    @Test
    fun `semantic validation rejects module declaration and operation cross reference drift`() {
        val invalid = listOf(
            validManifest().replaceFirst("\"loading\":\"REQUIRED\"", "\"loading\":\"OPTIONAL\""),
            validManifest().replaceFirst(
                "\"hostApi\":{\"major\":2,\"minMinor\":0}",
                "\"hostApi\":{\"major\":2,\"minMinor\":2,\"maxMinor\":1}",
            ),
            validManifest().replaceFirst("\"runtime/plugin.jar\"", "\"runtime/missing.jar\""),
            validManifest().replaceFirst("\"scope\":\"RUN_SESSION\"", "\"scope\":\"PLUGIN\""),
            validManifest().replaceFirst(
                "\"operationSurfaceIds\":[{\"pluginId\":\"dev.example\",\"localId\":\"attack\"}]",
                "\"operationSurfaceIds\":[]",
            ),
            validManifest().replaceFirst(
                "\"primaryRunOperation\":{\"surfaceId\":{\"pluginId\":\"dev.example\",\"localId\":\"attack\"}",
                "\"primaryRunOperation\":{\"surfaceId\":{\"pluginId\":\"dev.example\",\"localId\":\"other\"}",
            ),
            validManifest().replaceFirst(
                "{\"point\":\"ghostlock.operationSurface\"",
                "{\"point\":\"ghostlock.operationSurface\",\"implementationClass\":\"dev.example.AttackOperations\"",
            ),
            validManifest().replaceFirst(
                "\"minVersionCode\":1,\"maxVersionCode\":1",
                "\"minVersionCode\":2,\"maxVersionCode\":1",
            ),
            validManifest().replaceFirst(
                "\"interfaceClass\":\"dev.example.Provider\"",
                "\"interfaceClass\":\"dev.example.Provider\",\"beanClass\":\"dev.example.ProviderBean\"",
            ),
            validManifest().replaceFirst(
                "\"dependencies\":[]",
                "\"dependencies\":[{\"pluginId\":\"dev.example\",\"moduleId\":\"provider\",\"version\":{\"minVersionCode\":1}}]",
            ),
            validManifest()
                .replaceFirst(
                    "\"dependencies\":[]",
                    "\"dependencies\":[{\"pluginId\":\"dev.example\",\"moduleId\":\"provider\",\"version\":{\"minVersionCode\":1}}]",
                )
                .replaceFirst("\"loading\":\"OPTIONAL\"", "\"loading\":\"REQUIRED\""),
        )

        invalid.forEach { source ->
            assertFailsWith<IllegalArgumentException> { PluginMetadataCodecV2.decodeManifest(source) }
        }
    }

    @Test
    fun `module references require visibility from the declaring module`() {
        val customPoint = validManifest().replaceFirst(
            "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}}]",
            "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}},{\"point\":\"dev.example.provider\",\"id\":\"consumer\",\"implementationClass\":\"dev.example.ProviderImpl\",\"properties\":{}}]",
        )
        val crossModuleSurface = validManifest()
            .replaceFirst(
                "\"dependencies\":[{\"pluginId\":\"dev.example\",\"moduleId\":\"main\",\"version\":{\"minVersionCode\":1,\"maxVersionCode\":1}}]",
                "\"dependencies\":[]",
            )
            .replaceFirst(
                "\"extensions\":[],\"services\":[]",
                "\"extensions\":[${backendExtensionJson("providerBackend")}],\"services\":[]",
            )
        val crossModulePreparationTool = validManifest()
            .replaceFirst(
                "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}}]",
                "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}},{\"point\":\"ghostlock.extractor\",\"id\":\"extractor\",\"properties\":{\"catalogClass\":\"dev.example.Catalog\",\"preparationToolExtensionId\":\"extract\",\"operationSurfaceId\":{\"pluginId\":\"dev.example\",\"localId\":\"attack\"}}}]",
            )
            .replaceFirst(
                "\"extensions\":[],\"services\":[]",
                "\"extensions\":[{\"point\":\"ghostlock.preparationTool\",\"id\":\"extract\",\"properties\":{\"entryClass\":\"dev.example.ExtractEntry\",\"requestClass\":\"dev.example.ExtractRequest\"}}],\"services\":[]",
            )
        val unrelatedExternalDependency = validManifest()
            .replaceFirst(
                "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}}]",
                "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}},{\"point\":\"ghostlock.configurationImporter\",\"id\":\"importer\",\"implementationClass\":\"dev.example.Importer\",\"properties\":{\"configurationTypeId\":{\"ownerPluginId\":\"dev.external\",\"localId\":\"profile\"}}}]",
            )
            .replaceFirst(
                "{\"pluginId\":\"dev.example\",\"moduleId\":\"main\",\"version\":{\"minVersionCode\":1,\"maxVersionCode\":1}}",
                "{\"pluginId\":\"dev.external\",\"version\":{\"minVersionCode\":1}}",
            )

        listOf(
            customPoint to "extension point dev.example.provider in invisible module provider",
            crossModuleSurface to "backend operation surface OperationSurfaceIdModel(pluginId=dev.example, localId=attack) in invisible module main",
            crossModulePreparationTool to "preparation tool extract in invisible module provider",
            unrelatedExternalDependency to "configuration type references plugin dev.external without a visible dependency",
        ).forEach { (source, expected) ->
            val failure = assertFailsWith<IllegalArgumentException> {
                PluginMetadataCodecV2.decodeManifest(source)
            }
            kotlin.test.assertTrue(failure.message.orEmpty().contains(expected), failure.message)
        }
    }

    @Test
    fun `operation descriptor admission cross checks complete static declaration`() {
        val admitted = PluginMetadataCodecV2.admitManifest(validManifest()) { moduleId, path ->
            assertEquals("main", moduleId)
            assertEquals(DESCRIPTOR_PATH, path)
            validDescriptor().encodeToByteArray()
        }

        assertEquals("dev.example", admitted.manifest.plugin.id)
        assertEquals("attack", admitted.operationSurfaces.single().id.localId)
        assertEquals("run", admitted.operationSurfaces.single().operations.single().id)
        assertIs<OperationTypeModel.PluginDto>(
            admitted.operationSurfaces.single().operations.single().requestType,
        )
        assertIs<OperationTypeModel.PluginDto>(
            admitted.operationSurfaces.single().operations.single().successValueType,
        )
    }

    @Test
    fun `operation descriptor admission rejects missing stale and incompatible declarations`() {
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.admitManifest(validManifest()) { _, _ -> null }
        }
        listOf(
            validDescriptor().replaceFirst("\"pluginId\":\"dev.example\"", "\"pluginId\":\"dev.other\""),
            validDescriptor().replaceFirst(
                "\"serviceInterface\":\"dev.example.AttackOperations\"",
                "\"serviceInterface\":\"dev.example.OtherOperations\"",
            ),
            validDescriptor().replaceFirst(
                "\"operations\":[",
                "\"operations\":[{\"id\":\"run\",\"displayNameKey\":\"attack.run\",\"domains\":[\"HOST\"],\"requestType\":{\"kind\":\"BUILTIN\",\"builtin\":\"STRING\",\"nullable\":false},\"successValueType\":{\"kind\":\"BUILTIN\",\"builtin\":\"UNIT\",\"nullable\":false}},",
            ),
            validDescriptor().replaceFirst("\"kind\":\"PLUGIN_DTO\"", "\"kind\":\"UNKNOWN\""),
            validDescriptor().replaceFirst("\"moduleId\":\"main\"", "\"moduleId\":\"missing\""),
            validDescriptor().replaceFirst("\"moduleId\":\"main\"", "\"moduleId\":\"provider\""),
            validDescriptor().replaceFirst(
                "{\"kind\":\"PLUGIN_DTO\",\"type\":{\"pluginId\":\"dev.example\",\"moduleId\":\"main\",\"className\":\"dev.example.RunRequest\"},\"nullable\":false}",
                "{\"kind\":\"BUILTIN\",\"builtin\":\"STRING\",\"nullable\":false}",
            ),
            validDescriptor().replaceFirst("\"className\":\"dev.example.RunRequest\"},\"nullable\":false", "\"className\":\"dev.example.RunRequest\"},\"nullable\":true"),
        ).forEach { descriptor ->
            assertFailsWith<IllegalArgumentException> {
                PluginMetadataCodecV2.admitManifest(validManifest()) { _, _ ->
                    descriptor.encodeToByteArray()
                }
            }
        }
        assertFailsWith<IllegalArgumentException> {
            PluginMetadataCodecV2.admitManifest(
                validManifest().replace(
                    "\"operationId\":{\"localId\":\"run\"}",
                    "\"operationId\":{\"localId\":\"missing\"}",
                ),
            ) { _, _ -> validDescriptor().encodeToByteArray() }
        }
    }

    @Test
    fun `operation domains follow the complete manifest platform matrix`() {
        val targets = listOf(
            "ANDROID" to "ARM64",
            "DESKTOP_LINUX" to "X86_64",
            "DESKTOP_MACOS" to "ARM64",
            "DESKTOP_WINDOWS" to "X86_64",
            "UNIVERSAL" to "UNIVERSAL",
        )
        targets.forEach { (platform, architecture) ->
            val admitted = PluginMetadataCodecV2.admitManifest(
                manifestForTarget(platform, architecture),
            ) { _, _ -> validDescriptor().encodeToByteArray() }
            assertEquals(
                setOf(OperationDomainModel.HOST),
                admitted.operationSurfaces.single().operations.single().domains,
            )
        }

        val shellDescriptor = validDescriptor().replaceFirst(
            "\"domains\":[\"HOST\"]",
            "\"domains\":[\"SHIZUKU_SHELL\"]",
        )
        val android = PluginMetadataCodecV2.admitManifest(
            manifestForTarget("ANDROID", "ARM64"),
        ) { _, _ -> shellDescriptor.encodeToByteArray() }
        assertEquals(
            setOf(OperationDomainModel.SHIZUKU_SHELL),
            android.operationSurfaces.single().operations.single().domains,
        )
        targets.drop(1).forEach { (platform, architecture) ->
            assertFailsWith<IllegalArgumentException> {
                PluginMetadataCodecV2.admitManifest(
                    manifestForTarget(platform, architecture),
                ) { _, _ -> shellDescriptor.encodeToByteArray() }
            }
        }
    }

    @Test
    fun `semantic root binds descriptor and exact module identities`() {
        val manifest = PluginMetadataCodecV2.decodeManifest(validManifest())
        val reordered = PluginMetadataCodecV2.decodeManifest(
            validManifest().replace(
                "\"id\":\"dev.example\",\"versionCode\":1",
                "\"versionCode\":1,\"id\":\"dev.example\"",
            ),
        )
        val changed = PluginMetadataCodecV2.decodeManifest(
            validManifest()
                .replaceFirst("\"versionCode\":1", "\"versionCode\":2")
                .replace(
                    "\"minVersionCode\":1,\"maxVersionCode\":1",
                    "\"minVersionCode\":2,\"maxVersionCode\":2",
                ),
        )

        assertEquals(
            PluginMetadataCodecV2.semanticContentRoot(manifest),
            PluginMetadataCodecV2.semanticContentRoot(reordered),
        )
        assertNotEquals(
            PluginMetadataCodecV2.semanticContentRoot(manifest),
            PluginMetadataCodecV2.semanticContentRoot(changed),
        )
        assertEquals(listOf("main", "provider"), PluginMetadataCodecV2.exactModuleObjects(manifest).map { it.moduleId })
    }

    @Test
    fun `generated schema resource is byte identical to approved authority`() {
        val resource = javaClass.classLoader.getResourceAsStream("plugin-package-v2.schema.json")
        assertNotNull(resource)
        val generatedBytes = resource.use { it.readBytes() }
        val sourcePath = assertNotNull(System.getProperty("ghostlock.plugin.v2.schema.source"))
        assertEquals(File(sourcePath).readBytes().toList(), generatedBytes.toList())
    }

    private fun validManifest(): String = """
        {"format":{"major":2,"minor":0},"plugin":{"id":"dev.example","versionCode":1,"versionName":"Example"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[{"path":"runtime/plugin.jar","sha256":"$ZERO_SHA"},{"path":"i18n/en.properties","sha256":"$ZERO_SHA"}],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":["runtime/plugin.jar"],"extensionPoints":[],"extensions":[{"point":"ghostlock.backend","id":"backend","properties":{"uiFactoryClass":"dev.example.BackendUiFactory","operationSurfaceIds":[{"pluginId":"dev.example","localId":"attack"}],"primaryRunOperation":{"surfaceId":{"pluginId":"dev.example","localId":"attack"},"operationId":{"localId":"run"}}}},{"point":"ghostlock.operationSurface","id":"attack","properties":{"surfaceId":{"pluginId":"dev.example","localId":"attack"},"serviceInterface":"dev.example.AttackOperations","dispatcherClass":"dev.example.AttackDispatcher","requestEncoderClass":"dev.example.AttackRequestEncoder","descriptorResource":"$DESCRIPTOR_PATH"}}],"services":[{"interfaceClass":"dev.example.AttackOperations","implementationClass":"dev.example.AttackService","scope":"RUN_SESSION"}],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[{"namespace":"dev.example.messages","path":"i18n/en.properties"}]},"content":[{"id":"provider","loading":"OPTIONAL","dependencies":[{"pluginId":"dev.example","moduleId":"main","version":{"minVersionCode":1,"maxVersionCode":1}}],"codeRoots":[],"extensionPoints":[{"id":"dev.example.provider","interfaceClass":"dev.example.Provider","cardinality":"MANY"}],"extensions":[],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]}]}
    """.trimIndent()

    private fun manifestForTarget(platform: String, architecture: String): String =
        validManifest().replace(
            "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARM64\",\"minimumPlatformVersion\":31}",
            "\"target\":{\"platform\":\"$platform\",\"architecture\":\"$architecture\"}",
        )

    private fun typedResourceManifest(): String = validManifest()
        .replaceFirst(
            "\"files\":[",
            "\"files\":[{\"path\":\"data/profile.json\",\"sha256\":\"$ZERO_SHA\"},",
        )
        .replaceFirst(
            "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}}]",
            "\"descriptorResource\":\"$DESCRIPTOR_PATH\"}},{\"point\":\"ghostlock.configurationType\",\"id\":\"profile\",\"implementationClass\":\"dev.example.ProfileType\",\"properties\":{}}]",
        )
        .replaceFirst(
            "\"extensions\":[],\"services\":[],\"stateComponents\":[],\"nativeLibraries\":[],\"resources\":[]",
            "\"extensions\":[{\"point\":\"ghostlock.configurationResource\",\"id\":\"defaultProfile\",\"properties\":{\"configurationTypeId\":{\"ownerPluginId\":\"dev.example\",\"localId\":\"profile\"},\"resourceId\":\"profile\",\"displayNameKey\":\"profile.default\"}},{\"point\":\"ghostlock.artifactResource\",\"id\":\"profileArtifact\",\"properties\":{\"kind\":\"profile.json\",\"resourceId\":\"profile\",\"mediaType\":\"application/json\",\"displayNameKey\":\"profile.default\"}}],\"services\":[],\"stateComponents\":[],\"nativeLibraries\":[],\"resources\":[{\"id\":\"profile\",\"path\":\"data/profile.json\",\"mediaType\":\"application/json\"}]",
        )

    private fun typeInInvisibleModuleManifest(): String {
        val withoutMainType = typedResourceManifest().replaceFirst(configurationTypeExtension(), "")
        val typeModule = """{"id":"types","loading":"OPTIONAL","dependencies":[],"codeRoots":[],"extensionPoints":[],"extensions":[${configurationTypeExtension().removePrefix(",")}],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]}"""
        return withoutMainType.dropLast(2) + ",$typeModule]}"
    }

    private fun configurationTypeExtension(): String =
        ",{\"point\":\"ghostlock.configurationType\",\"id\":\"profile\",\"implementationClass\":\"dev.example.ProfileType\",\"properties\":{}}"

    private fun artifactResourceExtension(): String =
        ",{\"point\":\"ghostlock.artifactResource\",\"id\":\"profileArtifact\",\"properties\":{\"kind\":\"profile.json\",\"resourceId\":\"profile\",\"mediaType\":\"application/json\",\"displayNameKey\":\"profile.default\"}}"

    private fun validDescriptor(): String = """
        {"id":{"pluginId":"dev.example","localId":"attack"},"displayNameKey":"attack.surface","serviceInterface":"dev.example.AttackOperations","operations":[{"id":"run","displayNameKey":"attack.run","domains":["HOST"],"requestType":{"kind":"PLUGIN_DTO","type":{"pluginId":"dev.example","moduleId":"main","className":"dev.example.RunRequest"},"nullable":false},"successValueType":{"kind":"PLUGIN_DTO","type":{"pluginId":"dev.example","moduleId":"main","className":"dev.example.AttackResult"},"nullable":false}}]}
    """.trimIndent()

    private fun backendExtensionJson(id: String): String =
        """{"point":"ghostlock.backend","id":"$id","properties":{"uiFactoryClass":"dev.example.BackendUiFactory","operationSurfaceIds":[{"pluginId":"dev.example","localId":"attack"}],"primaryRunOperation":{"surfaceId":{"pluginId":"dev.example","localId":"attack"},"operationId":{"localId":"run"}}}}"""

    private companion object {
        const val ZERO_SHA = "0000000000000000000000000000000000000000000000000000000000000000"
        const val DESCRIPTOR_PATH =
            "META-INF/ghostlock/operation-descriptors/dev.example_main_attack.json"
    }
}
