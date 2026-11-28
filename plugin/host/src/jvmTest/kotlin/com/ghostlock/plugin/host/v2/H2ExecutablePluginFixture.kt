package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.PluginLogSink
import com.ghostlock.plugin.api.v2.PluginMessages
import com.ghostlock.plugin.api.v2.PluginValue
import dev.ghostlock.h2fixture.ConsumerA
import dev.ghostlock.h2fixture.ConsumerB
import dev.ghostlock.h2fixture.CustomRuntime
import dev.ghostlock.h2fixture.CustomUiFactory
import dev.ghostlock.h2fixture.CustomUiFactoryWrongConstructor
import dev.ghostlock.h2fixture.AttackDispatcher
import dev.ghostlock.h2fixture.AttackInputs
import dev.ghostlock.h2fixture.AttackRequestEncoder
import dev.ghostlock.h2fixture.AttackOperations
import dev.ghostlock.h2fixture.AttackRequest
import dev.ghostlock.h2fixture.AttackResult
import dev.ghostlock.h2fixture.AttackService
import dev.ghostlock.h2fixture.BackendInput
import dev.ghostlock.h2fixture.BackendUiFactory
import dev.ghostlock.h2fixture.BackendUiFactoryWrongConstructor
import dev.ghostlock.h2fixture.BadDispatcher
import dev.ghostlock.h2fixture.BadRequestEncoder
import dev.ghostlock.h2fixture.IsolatedClass
import dev.ghostlock.h2fixture.HostScopedService
import dev.ghostlock.h2fixture.HostScopedServiceImpl
import dev.ghostlock.h2fixture.OwnerContract
import dev.ghostlock.h2fixture.OwnerPoint
import dev.ghostlock.h2fixture.OptionalAttackService
import dev.ghostlock.h2fixture.PluginScopedService
import dev.ghostlock.h2fixture.PluginScopedServiceImpl
import dev.ghostlock.h2fixture.PreparationScopedService
import dev.ghostlock.h2fixture.PreparationScopedServiceImpl
import dev.ghostlock.h2fixture.ProviderBean
import dev.ghostlock.h2fixture.Profile
import dev.ghostlock.h2fixture.OptionalProfile
import dev.ghostlock.h2fixture.OptionalProfileImporter
import dev.ghostlock.h2fixture.OptionalProfileType
import dev.ghostlock.h2fixture.ProfileExporter
import dev.ghostlock.h2fixture.ProfileImporter
import dev.ghostlock.h2fixture.ProfileType
import dev.ghostlock.h2fixture.PreparationReport
import dev.ghostlock.h2fixture.PreparationRequestFixture
import dev.ghostlock.h2fixture.PreparationToolFixture
import dev.ghostlock.h2fixture.WrongProfileType
import dev.ghostlock.h2fixture.ProviderUi
import dev.ghostlock.h2fixture.ProviderUiImpl
import dev.ghostlock.h2fixture.RuntimeEvents
import dev.ghostlock.h2fixture.RunScopedService
import dev.ghostlock.h2fixture.RunScopedServiceImpl
import dev.ghostlock.h2fixture.ScopedService
import dev.ghostlock.h2fixture.ScopedServiceImpl
import dev.ghostlock.h2fixture.Settings
import dev.ghostlock.h2fixture.SettingsComponent
import dev.ghostlock.h2fixture.InvalidDefaultComponent
import dev.ghostlock.h2fixture.MissingSerializerComponent
import dev.ghostlock.h2fixture.PlainState
import dev.ghostlock.h2fixture.ThrowingLoadComponent
import dev.ghostlock.h2fixture.ThrowingExtension
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.MutableStateFlow

internal const val H2_PLUGIN_ID = "dev.ghostlock.h2fixture"

internal data class H2FixtureArchive(
    val archive: Path,
    val ownerClassName: String = "dev.ghostlock.h2fixture.OwnerContract",
    val pointClassName: String = "dev.ghostlock.h2fixture.OwnerPoint",
    val serviceClassName: String = "dev.ghostlock.h2fixture.ScopedService",
    val stateClassName: String = "dev.ghostlock.h2fixture.Settings",
)

internal fun h2FixtureArchive(
    root: Path,
    duplicateOwnerInConsumer: Boolean = false,
    protectedClassInConsumer: Boolean = false,
    misownedServiceImplementation: Boolean = false,
    optionalBrokenOperation: Boolean = false,
    requiredBrokenUiFactory: Boolean = false,
    optionalBrokenUiFactory: Boolean = false,
    requiredWrongUiConstructor: Boolean = false,
    optionalWrongUiConstructor: Boolean = false,
    requiredMisownedUiFactory: Boolean = false,
    optionalMisownedUiFactory: Boolean = false,
    wrongConfigurationTypeId: Boolean = false,
    requiredBrokenPreparationTool: Boolean = false,
    optionalBrokenPreparationTool: Boolean = false,
): H2FixtureArchive {
    val descriptorPath = "META-INF/ghostlock/operation-descriptors/${H2_PLUGIN_ID}_main_attack.json"
    val descriptor = """
        {"id":{"pluginId":"$H2_PLUGIN_ID","localId":"attack"},"displayNameKey":"surface.attack","serviceInterface":"dev.ghostlock.h2fixture.AttackOperations","operations":[{"id":"run","displayNameKey":"operation.run","domains":["HOST"],"requestType":{"kind":"PLUGIN_DTO","type":{"pluginId":"$H2_PLUGIN_ID","moduleId":"main","className":"dev.ghostlock.h2fixture.AttackRequest"},"nullable":false},"successValueType":{"kind":"PLUGIN_DTO","type":{"pluginId":"$H2_PLUGIN_ID","moduleId":"main","className":"dev.ghostlock.h2fixture.AttackResult"},"nullable":false}}]}
    """.trimIndent().encodeToByteArray()
    val optionalDescriptorPath = "META-INF/ghostlock/operation-descriptors/${H2_PLUGIN_ID}_consumerB_optional.json"
    val optionalDescriptor = """
        {"id":{"pluginId":"$H2_PLUGIN_ID","localId":"optional"},"displayNameKey":"surface.optional","serviceInterface":"dev.ghostlock.h2fixture.AttackOperations","operations":[{"id":"run","displayNameKey":"operation.run","domains":["HOST"],"requestType":{"kind":"PLUGIN_DTO","type":{"pluginId":"$H2_PLUGIN_ID","moduleId":"main","className":"dev.ghostlock.h2fixture.AttackRequest"},"nullable":false},"successValueType":{"kind":"PLUGIN_DTO","type":{"pluginId":"$H2_PLUGIN_ID","moduleId":"main","className":"dev.ghostlock.h2fixture.AttackResult"},"nullable":false}}]}
    """.trimIndent().encodeToByteArray()
    val ownerJar = classJar(arrayOf(
        OwnerContract::class.java,
        OwnerPoint::class.java,
        ProviderBean::class.java,
        Profile::class.java,
        ProfileImporter::class.java,
        ProfileExporter::class.java,
        ProfileType::class.java,
        WrongProfileType::class.java,
        PreparationRequestFixture::class.java,
        PreparationReport::class.java,
        PreparationToolFixture::class.java,
        ProviderUi::class.java,
        BackendInput::class.java,
        BackendUiFactory::class.java,
        BackendUiFactoryWrongConstructor::class.java,
        ScopedService::class.java,
        ScopedServiceImpl::class.java,
        HostScopedService::class.java,
        HostScopedServiceImpl::class.java,
        PluginScopedService::class.java,
        PluginScopedServiceImpl::class.java,
        PreparationScopedService::class.java,
        PreparationScopedServiceImpl::class.java,
        RunScopedService::class.java,
        RunScopedServiceImpl::class.java,
        AttackOperations::class.java,
        AttackService::class.java,
        AttackDispatcher::class.java,
        AttackRequestEncoder::class.java,
        AttackRequest::class.java,
        AttackInputs::class.java,
        AttackResult::class.java,
        Settings::class.java,
        SettingsComponent::class.java,
        InvalidDefaultComponent::class.java,
        MissingSerializerComponent::class.java,
        PlainState::class.java,
        ThrowingLoadComponent::class.java,
        RuntimeEvents::class.java,
    ), mapOf(descriptorPath to descriptor))
    val consumerAJar = classJar(arrayOf(
        ConsumerA::class.java,
        ProviderUiImpl::class.java,
        *if (duplicateOwnerInConsumer) arrayOf(OwnerContract::class.java) else emptyArray(),
        *if (protectedClassInConsumer) arrayOf(com.ghostlock.plugin.api.v2.PluginContext::class.java) else emptyArray(),
    ))
    val consumerBJar = classJar(
        arrayOf(
            ConsumerB::class.java,
            ThrowingExtension::class.java,
            BadDispatcher::class.java,
            BadRequestEncoder::class.java,
            OptionalAttackService::class.java,
            CustomUiFactory::class.java,
            CustomUiFactoryWrongConstructor::class.java,
            CustomRuntime::class.java,
            OptionalProfile::class.java,
            OptionalProfileType::class.java,
            OptionalProfileImporter::class.java,
        ),
        if (optionalBrokenOperation) mapOf(optionalDescriptorPath to optionalDescriptor) else emptyMap(),
    )
    val isolatedJar = classJar(arrayOf(IsolatedClass::class.java))
    val files = linkedMapOf(
        "runtime/owner.jar" to ownerJar,
        "runtime/consumer-a.jar" to consumerAJar,
        "runtime/consumer-b.jar" to consumerBJar,
        "runtime/isolated.jar" to isolatedJar,
        "data/profile.json" to "{\"cpu\":4}".encodeToByteArray(),
        "data/kernel.ko" to byteArrayOf(0x7f, 0x45, 0x4c, 0x46),
        "native/libfixture.so" to byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 0x02),
        "data/optional-profile.json" to "{\"cpu\":9}".encodeToByteArray(),
    )
    val declarations = files.entries.joinToString(",") { (path, bytes) ->
        """{"path":"$path","sha256":"${bytes.sha256()}"}"""
    }
    val dependency =
        """{"pluginId":"$H2_PLUGIN_ID","moduleId":"main","version":{"minVersionCode":1,"maxVersionCode":1}}"""
    val consumerServices = if (misownedServiceImplementation) {
        """{"interfaceClass":"dev.ghostlock.h2fixture.ScopedService","implementationClass":"dev.ghostlock.h2fixture.ScopedServiceImpl","scope":"UI_SESSION"}"""
    } else ""
    val optionalOperationExtension = if (optionalBrokenOperation) {
        """,{"point":"ghostlock.operationSurface","id":"optional","properties":{"surfaceId":{"pluginId":"$H2_PLUGIN_ID","localId":"optional"},"serviceInterface":"dev.ghostlock.h2fixture.AttackOperations","dispatcherClass":"dev.ghostlock.h2fixture.BadDispatcher","requestEncoderClass":"dev.ghostlock.h2fixture.BadRequestEncoder","descriptorResource":"$optionalDescriptorPath"}}"""
    } else ""
    val optionalOperationService = if (optionalBrokenOperation) {
        """{"interfaceClass":"dev.ghostlock.h2fixture.AttackOperations","implementationClass":"dev.ghostlock.h2fixture.OptionalAttackService","scope":"RUN_SESSION"}"""
    } else ""
    val optionalPreparationExtensions = if (optionalBrokenPreparationTool) {
        """,{"point":"ghostlock.configurationType","id":"optionalProfile","implementationClass":"dev.ghostlock.h2fixture.OptionalProfileType","properties":{}},{"point": "ghostlock.configurationResource","id":"optionalProfileResource","properties":{"configurationTypeId":{"ownerPluginId":"$H2_PLUGIN_ID","localId":"optionalProfile"},"resourceId":"optionalProfile","displayNameKey":"profile.optional"}},{"point":"ghostlock.configurationImporter","id":"optionalProfileImport","implementationClass":"dev.ghostlock.h2fixture.OptionalProfileImporter","properties":{"configurationTypeId":{"ownerPluginId":"$H2_PLUGIN_ID","localId":"optionalProfile"}}},{"point":"ghostlock.preparationTool","id":"optionalPrepare","properties":{"entryClass":"dev.ghostlock.h2fixture.Missing","requestClass":"dev.ghostlock.h2fixture.PreparationRequestFixture","reportClass":"dev.ghostlock.h2fixture.PreparationReport"}}"""
    } else ""
    val backendUiFactory = when {
        requiredBrokenUiFactory -> "dev.ghostlock.h2fixture.ScopedServiceImpl"
        requiredWrongUiConstructor -> "dev.ghostlock.h2fixture.BackendUiFactoryWrongConstructor"
        requiredMisownedUiFactory -> "dev.ghostlock.h2fixture.ProviderUiImpl"
        else -> "dev.ghostlock.h2fixture.BackendUiFactory"
    }
    val customUiFactory = when {
        optionalBrokenUiFactory -> "dev.ghostlock.h2fixture.ConsumerB"
        optionalWrongUiConstructor -> "dev.ghostlock.h2fixture.CustomUiFactoryWrongConstructor"
        optionalMisownedUiFactory -> "dev.ghostlock.h2fixture.BackendUiFactory"
        else -> "dev.ghostlock.h2fixture.CustomUiFactory"
    }
    val profileType = if (wrongConfigurationTypeId) {
        "dev.ghostlock.h2fixture.WrongProfileType"
    } else {
        "dev.ghostlock.h2fixture.ProfileType"
    }
    val preparationEntry = if (requiredBrokenPreparationTool) {
        "dev.ghostlock.h2fixture.ProfileType"
    } else {
        "dev.ghostlock.h2fixture.PreparationToolFixture"
    }
    val manifest = """
        {"format":{"major":2,"minor":0},"plugin":{"id":"$H2_PLUGIN_ID","versionCode":1,"versionName":"1"},"target":{"platform":"DESKTOP_LINUX","architecture":"X86_64"},"hostApi":{"major":2,"minMinor":0},"files":[$declarations],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":["runtime/owner.jar"],"extensionPoints":[{"id":"$H2_PLUGIN_ID.point","interfaceClass":"dev.ghostlock.h2fixture.OwnerPoint","cardinality":"MANY"},{"id":"$H2_PLUGIN_ID.bean","beanClass":"dev.ghostlock.h2fixture.ProviderBean","cardinality":"MANY"}],"extensions":[{"point":"ghostlock.configurationType","id":"profile","implementationClass":"dev.ghostlock.h2fixture.ProfileType","properties":{}},{"point":"ghostlock.configurationResource","id":"defaultProfile","properties":{"configurationTypeId":{"ownerPluginId":"$H2_PLUGIN_ID","localId":"profile"},"resourceId":"profile","displayNameKey":"profile.default"}},{"point":"ghostlock.artifactResource","id":"kernel","properties":{"kind":"kernel.ko","resourceId":"kernel","mediaType":"application/octet-stream","displayNameKey":"kernel.default"}},{"point":"ghostlock.operationSurface","id":"attack","properties":{"surfaceId":{"pluginId":"$H2_PLUGIN_ID","localId":"attack"},"serviceInterface":"dev.ghostlock.h2fixture.AttackOperations","dispatcherClass":"dev.ghostlock.h2fixture.AttackDispatcher","requestEncoderClass":"dev.ghostlock.h2fixture.AttackRequestEncoder","descriptorResource":"$descriptorPath"}}],"services":[{"interfaceClass":"dev.ghostlock.h2fixture.HostScopedService","implementationClass":"dev.ghostlock.h2fixture.HostScopedServiceImpl","scope":"HOST"},{"interfaceClass":"dev.ghostlock.h2fixture.PluginScopedService","implementationClass":"dev.ghostlock.h2fixture.PluginScopedServiceImpl","scope":"PLUGIN"},{"interfaceClass":"dev.ghostlock.h2fixture.ScopedService","implementationClass":"dev.ghostlock.h2fixture.ScopedServiceImpl","scope":"UI_SESSION"},{"interfaceClass":"dev.ghostlock.h2fixture.PreparationScopedService","implementationClass":"dev.ghostlock.h2fixture.PreparationScopedServiceImpl","scope":"PREPARATION_SESSION"},{"interfaceClass":"dev.ghostlock.h2fixture.RunScopedService","implementationClass":"dev.ghostlock.h2fixture.RunScopedServiceImpl","scope":"RUN_SESSION"},{"interfaceClass":"dev.ghostlock.h2fixture.AttackOperations","implementationClass":"dev.ghostlock.h2fixture.AttackService","scope":"RUN_SESSION"}],"stateComponents":[{"id":"settings","implementationClass":"dev.ghostlock.h2fixture.SettingsComponent","stateClass":"dev.ghostlock.h2fixture.Settings","storage":"settings"},{"id":"invalidDefault","implementationClass":"dev.ghostlock.h2fixture.InvalidDefaultComponent","stateClass":"dev.ghostlock.h2fixture.Settings","storage":"invalidDefault"},{"id":"missingSerializer","implementationClass":"dev.ghostlock.h2fixture.MissingSerializerComponent","stateClass":"dev.ghostlock.h2fixture.PlainState","storage":"missingSerializer"},{"id":"throwingLoad","implementationClass":"dev.ghostlock.h2fixture.ThrowingLoadComponent","stateClass":"dev.ghostlock.h2fixture.Settings","storage":"throwingLoad"}],"nativeLibraries":[{"logicalName":"fixture","path":"native/libfixture.so","platform":"DESKTOP_LINUX","architecture":"X86_64"}],"resources":[{"id":"profile","path":"data/profile.json","mediaType":"application/json"},{"id":"kernel","path":"data/kernel.ko","mediaType":"application/octet-stream"}],"i18n":[]},"content":[{"id":"consumerA","loading":"OPTIONAL","dependencies":[$dependency],"codeRoots":["runtime/consumer-a.jar"],"extensionPoints":[],"extensions":[{"point":"$H2_PLUGIN_ID.point","id":"a","implementationClass":"dev.ghostlock.h2fixture.ConsumerA","properties":{},"order":20},{"point":"$H2_PLUGIN_ID.bean","id":"physical","properties":{"label":"cpu"},"order":5}],"services":[$consumerServices],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},{"id":"consumerB","loading":"OPTIONAL","dependencies":[$dependency],"codeRoots":["runtime/consumer-b.jar"],"extensionPoints":[],"extensions":[{"point":"$H2_PLUGIN_ID.point","id":"b","implementationClass":"dev.ghostlock.h2fixture.ConsumerB","properties":{},"order":10},{"point":"$H2_PLUGIN_ID.point","id":"throws","implementationClass":"dev.ghostlock.h2fixture.ThrowingExtension","properties":{},"order":30}$optionalOperationExtension$optionalPreparationExtensions],"services":[$optionalOperationService],"stateComponents":[],"nativeLibraries":[],"resources":[{"id":"optionalProfile","path":"data/optional-profile.json","mediaType":"application/json"}],"i18n":[]},{"id":"isolated","loading":"OPTIONAL","dependencies":[],"codeRoots":["runtime/isolated.jar"],"extensionPoints":[],"extensions":[],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},{"id":"broken","loading":"OPTIONAL","dependencies":[$dependency],"codeRoots":[],"extensionPoints":[],"extensions":[{"point":"$H2_PLUGIN_ID.point","id":"broken","implementationClass":"dev.ghostlock.h2fixture.Missing","properties":{}}],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]}]}
    """.trimIndent()
        .replace("dev.ghostlock.h2fixture.ProfileType", profileType)
        .replace(
            """{"point":"ghostlock.configurationResource"""",
            """{"point":"ghostlock.configurationImporter","id":"profileImport","implementationClass":"dev.ghostlock.h2fixture.ProfileImporter","properties":{"configurationTypeId":{"ownerPluginId":"$H2_PLUGIN_ID","localId":"profile"}}},{"point":"ghostlock.configurationExporter","id":"profileExport","implementationClass":"dev.ghostlock.h2fixture.ProfileExporter","properties":{"configurationTypeId":{"ownerPluginId":"$H2_PLUGIN_ID","localId":"profile"}}},{"point":"ghostlock.preparationTool","id":"prepare","properties":{"entryClass":"$preparationEntry","requestClass":"dev.ghostlock.h2fixture.PreparationRequestFixture","reportClass":"dev.ghostlock.h2fixture.PreparationReport"}},{"point":"ghostlock.configurationResource"""",
        )
        .replace(
            """{"id":"$H2_PLUGIN_ID.bean","beanClass":"dev.ghostlock.h2fixture.ProviderBean","cardinality":"MANY"}""",
            """{"id":"$H2_PLUGIN_ID.bean","beanClass":"dev.ghostlock.h2fixture.ProviderBean","cardinality":"MANY"},{"id":"$H2_PLUGIN_ID.providerUi","interfaceClass":"dev.ghostlock.h2fixture.ProviderUi","cardinality":"MANY"}""",
        )
        .replace(
            """"extensions":[{"point":"ghostlock.configurationType"""",
            """"extensions":[{"point":"ghostlock.backend","id":"backend","properties":{"uiFactoryClass":"$backendUiFactory","operationSurfaceIds":[{"pluginId":"$H2_PLUGIN_ID","localId":"attack"}],"primaryRunOperation":{"surfaceId":{"pluginId":"$H2_PLUGIN_ID","localId":"attack"},"operationId":{"localId":"run"}}}},{"point":"ghostlock.configurationType"""",
        )
        .replace(
            """{"point":"$H2_PLUGIN_ID.bean","id":"physical","properties":{"label":"cpu"},"order":5}""",
            """{"point":"$H2_PLUGIN_ID.bean","id":"physical","properties":{"label":"cpu"},"order":5},{"point":"$H2_PLUGIN_ID.providerUi","id":"providerUi","implementationClass":"dev.ghostlock.h2fixture.ProviderUiImpl","properties":{}}""",
        )
        .replace(
            """"extensions":[{"point":"$H2_PLUGIN_ID.point","id":"b"""",
            """"extensions":[{"point":"ghostlock.customExecutor","id":"custom","properties":{"uiFactoryClass":"$customUiFactory","runtimeEntryClass":"dev.ghostlock.h2fixture.CustomRuntime"}},{"point":"$H2_PLUGIN_ID.point","id":"b"""",
        )
        .encodeToByteArray()
    val archive = root.resolve("h2.glplugin.zip")
    Files.write(archive, storedZip(linkedMapOf("manifest.json" to manifest).apply { putAll(files) }))
    return H2FixtureArchive(archive)
}

internal fun h2Environment(): PluginRuntimeEnvironment = PluginRuntimeEnvironment(
    messages = object : PluginMessages {
        override val locale = MutableStateFlow("en")

        override fun message(key: String, arguments: Map<String, PluginValue>): String = key
    },
    logs = PluginLogSink { },
)

private fun classJar(roots: Array<out Class<*>>, extraEntries: Map<String, ByteArray> = emptyMap()): ByteArray {
    val entries = linkedMapOf<String, ByteArray>()
    roots.forEach { root ->
        val classesRoot = Path.of(root.protectionDomain.codeSource.location.toURI())
        val packagePath = root.packageName.replace('.', '/')
        val simplePrefix = root.simpleName.substringBefore('$')
        if (Files.isDirectory(classesRoot)) {
            val directory = classesRoot.resolve(packagePath)
            Files.list(directory).use { paths ->
                paths.filter { path ->
                    val name = path.fileName.toString()
                    name == "$simplePrefix.class" || name.startsWith("${simplePrefix}\$")
                }.sorted().forEach { path ->
                    entries["$packagePath/${path.fileName}"] = Files.readAllBytes(path)
                }
            }
        } else {
            JarFile(classesRoot.toFile()).use { jar ->
                jar.entries().asSequence()
                    .filter { entry ->
                        val name = entry.name.substringAfterLast('/')
                        entry.name.startsWith("$packagePath/") &&
                            (name == "$simplePrefix.class" || name.startsWith("${simplePrefix}\$"))
                    }
                    .sortedBy { it.name }
                    .forEach { entry -> entries[entry.name] = jar.getInputStream(entry).readBytes() }
            }
        }
    }
    entries.putAll(extraEntries)
    return storedZip(entries)
}

private fun storedZip(entries: Map<String, ByteArray>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        entries.forEach { (name, bytes) ->
            val crc = CRC32().apply { update(bytes) }
            zip.putNextEntry(ZipEntry(name).apply {
                method = ZipEntry.STORED
                size = bytes.size.toLong()
                compressedSize = size
                this.crc = crc.value
                time = 0
            })
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return output.toByteArray()
}

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
