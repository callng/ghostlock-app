package com.ghostlock.plugin.core.v2

import kotlinx.serialization.json.JsonObject

data class PluginPackageManifestV2(
    val format: ContractVersionModel,
    val plugin: PluginInfoModel,
    val target: TargetModel,
    val hostApi: HostApiRangeModel,
    val files: List<FileModel>,
    val main: ModuleModel,
    val content: List<ModuleModel>,
    internal val source: JsonObject,
) {
    val modules: List<ModuleModel> = listOf(main) + content
}

data class ExactPackageObjectModel(
    val plugin: PluginInfoModel,
    val target: TargetModel,
    val semanticContentRoot: String,
)

data class ExactModuleObjectModel(
    val exactPackage: ExactPackageObjectModel,
    val moduleId: String,
    val loading: ModuleLoadingModel,
)

data class ContractVersionModel(val major: Int, val minor: Int)

data class PluginInfoModel(
    val id: String,
    val versionCode: Long,
    val versionName: String,
    val name: String?,
    val vendor: String?,
)

enum class PlatformModel { ANDROID, DESKTOP_LINUX, DESKTOP_MACOS, DESKTOP_WINDOWS, UNIVERSAL }

enum class ArchitectureModel { ARM64, ARMV7, X86, X86_64, UNIVERSAL }

data class TargetModel(
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val minimumPlatformVersion: Int?,
)

data class HostApiRangeModel(
    val major: Int,
    val minMinor: Int,
    val maxMinor: Int?,
)

data class FileModel(
    val path: String,
    val sha256: String,
)

data class PluginVersionRangeModel(
    val minVersionCode: Long,
    val maxVersionCode: Long?,
)

data class DependencyModel(
    val pluginId: String,
    val moduleId: String?,
    val version: PluginVersionRangeModel,
)

enum class ModuleLoadingModel { REQUIRED, OPTIONAL }

data class ModuleModel(
    val id: String,
    val loading: ModuleLoadingModel,
    val target: TargetModel?,
    val dependencies: List<DependencyModel>,
    val codeRoots: List<String>,
    val extensionPoints: List<ExtensionPointModel>,
    val extensions: List<ExtensionModel>,
    val services: List<ServiceModel>,
    val stateComponents: List<StateComponentModel>,
    val nativeLibraries: List<NativeLibraryModel>,
    val resources: List<ResourceModel>,
    val i18n: List<I18nBundleModel>,
)

enum class ExtensionPointCardinalityModel { ONE, ZERO_OR_ONE, MANY }

data class ExtensionPointModel(
    val id: String,
    val interfaceClass: String?,
    val beanClass: String?,
    val cardinality: ExtensionPointCardinalityModel,
)

data class ExtensionModel(
    val point: String,
    val id: String,
    val implementationClass: String?,
    val properties: JsonObject,
    val order: Int?,
    val coreProperties: CoreExtensionPropertiesModel?,
)

enum class ServiceScopeModel { HOST, PLUGIN, UI_SESSION, RUN_SESSION }

data class ServiceModel(
    val interfaceClass: String,
    val implementationClass: String,
    val scope: ServiceScopeModel,
)

data class StateComponentModel(
    val id: String,
    val implementationClass: String,
    val stateClass: String,
    val storage: String,
)

data class NativeLibraryModel(
    val logicalName: String,
    val path: String,
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val elfClass: Int?,
    val elfMachine: Int?,
)

data class ResourceModel(
    val id: String,
    val path: String,
    val mediaType: String?,
)

data class I18nBundleModel(
    val namespace: String,
    val path: String,
)

data class AdmittedPluginPackageV2(
    val manifest: PluginPackageManifestV2,
    val operationSurfaces: List<OperationSurfaceDeclarationModel>,
)

data class OperationSurfaceIdModel(
    val pluginId: String,
    val localId: String,
)

data class OperationRefModel(
    val surfaceId: OperationSurfaceIdModel,
    val operationId: String,
)

data class PluginTypeIdModel(
    val pluginId: String,
    val moduleId: String,
    val className: String,
)

enum class OperationDomainModel { HOST, SHIZUKU_SHELL }

enum class BuiltinOperationTypeModel {
    UNIT,
    BOOLEAN,
    INT8,
    INT16,
    INT32,
    INT64,
    UINT8,
    UINT16,
    UINT32,
    UINT64,
    FLOAT32,
    FLOAT64,
    DECIMAL,
    STRING,
    BYTES,
}

sealed interface OperationTypeModel {
    val nullable: Boolean

    data class Builtin(
        val kind: BuiltinOperationTypeModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class ListType(
        val element: OperationTypeModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class StringMapType(
        val value: OperationTypeModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class PluginDto(
        val id: PluginTypeIdModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class ConfigurationRefType(
        val valueType: PluginTypeIdModel,
        override val nullable: Boolean,
    ) : OperationTypeModel

    data class ArtifactRefType(
        override val nullable: Boolean,
    ) : OperationTypeModel
}

data class OperationDeclarationModel(
    val id: String,
    val displayNameKey: String,
    val domains: Set<OperationDomainModel>,
    val requestType: OperationTypeModel,
    val successValueType: OperationTypeModel,
    val requestSlots: List<OperationRequestSlotModel> = emptyList(),
)

data class OperationRequestSlotModel(
    val id: String,
    val required: Boolean,
    val type: OperationTypeModel,
    val artifactKind: String,
)

data class OperationSurfaceDeclarationModel(
    val id: OperationSurfaceIdModel,
    val displayNameKey: String,
    val serviceInterface: String,
    val operations: List<OperationDeclarationModel>,
)

data class ConfigurationTypeIdModel(
    val ownerPluginId: String,
    val localId: String,
)

sealed interface CoreExtensionPropertiesModel

data class ConsumerExtensionBeanModel(
    val rootOperation: OperationRefModel,
    val operationSurfaceIds: List<OperationSurfaceIdModel>,
    val inputAssemblerClass: String,
    val optionsFactoryClass: String,
    val modalContentFactoryClass: String?,
) : CoreExtensionPropertiesModel

data class ConfigurationSourceBeanModel(
    val outputKind: String,
    val configurationTypeId: ConfigurationTypeIdModel?,
    val artifactKind: String?,
    val domains: Set<OperationDomainModel>,
) : CoreExtensionPropertiesModel

data class ConfigurationRepositoryBeanModel(
    val documentClass: String,
    val editorFactoryClass: String?,
) : CoreExtensionPropertiesModel

data object ExtractionCatalogBeanModel : CoreExtensionPropertiesModel

data class ConfigurationResourceBeanModel(
    val configurationTypeId: ConfigurationTypeIdModel,
    val resourceId: String,
    val displayNameKey: String,
) : CoreExtensionPropertiesModel

data class ArtifactResourceBeanModel(
    val kind: String,
    val resourceId: String,
    val mediaType: String,
    val displayNameKey: String,
) : CoreExtensionPropertiesModel

data class OperationSurfaceBeanModel(
    val surfaceId: OperationSurfaceIdModel,
    val serviceInterface: String,
    val dispatcherClass: String,
    val requestEncoderClass: String,
    val descriptorResource: String,
) : CoreExtensionPropertiesModel
