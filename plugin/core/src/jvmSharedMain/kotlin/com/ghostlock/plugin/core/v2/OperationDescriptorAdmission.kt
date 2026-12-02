package com.ghostlock.plugin.core.v2

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.json.JsonObject

internal object OperationDescriptorAdmission {
    fun validate(
        manifest: PluginPackageManifestV2,
        resource: (moduleId: String, resourcePath: String) -> ByteArray?,
        includedModuleIds: Set<String> = manifest.modules.mapTo(linkedSetOf(), ModuleModel::id),
    ): List<OperationSurfaceDeclarationModel> {
        val admitted = linkedMapOf<OperationSurfaceIdModel, OperationSurfaceDeclarationModel>()
        manifest.modules.filter { it.id in includedModuleIds }.forEach { module ->
            module.extensions.forEach { extension ->
                val bean = extension.coreProperties as? OperationSurfaceBeanModel ?: return@forEach
                val expectedName = resourceName(manifest.plugin.id, module.id, bean.surfaceId.localId)
                require(bean.descriptorResource == "$DESCRIPTOR_PREFIX$expectedName") {
                    "operation descriptor resource does not match plugin/module/surface identity"
                }
                val bytes = requireNotNull(resource(module.id, bean.descriptorResource)) {
                    "missing operation descriptor resource ${bean.descriptorResource} in module ${module.id}"
                }
                val descriptor = parseDescriptor(decodeUtf8(bytes), manifest, module)
                require(descriptor.id == bean.surfaceId) {
                    "operation descriptor surface identity differs from extension bean"
                }
                require(descriptor.serviceInterface == bean.serviceInterface) {
                    "operation descriptor service interface differs from extension bean"
                }
                require(admitted.put(descriptor.id, descriptor) == null) {
                    "duplicate admitted operation surface ${descriptor.id}"
                }
            }
        }

        manifest.modules.filter { it.id in includedModuleIds }.flatMap(ModuleModel::extensions).forEach { extension ->
            val consumer = extension.coreProperties as? ConsumerExtensionBeanModel ?: return@forEach
            val root = consumer.rootOperation
            if (root.surfaceId.pluginId == manifest.plugin.id) {
                val surface = admitted[root.surfaceId]
                    ?: fail("consumer root operation references an unadmitted surface")
                val operation = surface.operations.singleOrNull { it.id == root.operationId }
                requireNotNull(operation) { "consumer root operation does not exist in its surface descriptor" }
                require(operation.requestType is OperationTypeModel.PluginDto && !operation.requestType.nullable) {
                    "consumer root operation request must be a non-null PluginDto"
                }
                require(consumer.operationSurfaceIds.contains(root.surfaceId)) {
                    "consumer root operation surface must be listed in operationSurfaceIds"
                }
            } else {
                require(consumer.operationSurfaceIds.contains(root.surfaceId)) {
                    "consumer root operation surface must be listed in operationSurfaceIds"
                }
            }
        }
        return admitted.values.toList()
    }

    private fun parseDescriptor(
        source: String,
        manifest: PluginPackageManifestV2,
        module: ModuleModel,
    ): OperationSurfaceDeclarationModel {
        val root = PluginMetadataCodecV2.parseJsonObject(source, "operation descriptor")
        val reader = root.reader(
            "operationDescriptor",
            setOf("id", "displayNameKey", "serviceInterface", "operations"),
        )
        val id = surfaceId(reader.obj("id"))
        require(id.pluginId == manifest.plugin.id) {
            "operation descriptor must be owned by the declaring plugin"
        }
        val displayNameKey = requireId(reader.string("displayNameKey"))
        val serviceInterface = requireClassName(reader.string("serviceInterface"))
        val operations = reader.array("operations").objects("operationDescriptor.operations")
            .map { operation(it, id, manifest, module) }
        require(operations.isNotEmpty()) { "operation surface must contain at least one operation" }
        require(operations.map(OperationDeclarationModel::id).toSet().size == operations.size) {
            "operation ids must be unique within a surface"
        }
        return OperationSurfaceDeclarationModel(id, displayNameKey, serviceInterface, operations)
    }

    private fun operation(
        value: JsonObject,
        surfaceId: OperationSurfaceIdModel,
        manifest: PluginPackageManifestV2,
        module: ModuleModel,
    ): OperationDeclarationModel {
        val reader = value.reader(
            "operation",
            setOf("id", "displayNameKey", "domains", "requestType", "successValueType"),
            setOf("id", "displayNameKey", "domains", "requestType", "successValueType", "requestSlots"),
        )
        val id = reader.id("id")
        val displayNameKey = requireId(reader.string("displayNameKey"))
        val domains = reader.array("domains").strings("operation.domains")
            .map { enumValue<OperationDomainModel>(it, "operation domain") }
        require(domains.isNotEmpty()) { "operation domains must not be empty" }
        require(domains.size == domains.toSet().size) { "operation domains must be unique" }
        val target = module.target ?: manifest.target
        domains.forEach { domain ->
            require(domainCompatible(target.platform, domain)) {
                "operation domain $domain is incompatible with module target ${target.platform}"
            }
        }
        val requestType = operationType(reader.obj("requestType"), manifest, module)
        val successValueType = operationType(reader.obj("successValueType"), manifest, module)
        val slotArray = value["requestSlots"]?.let {
            it as? kotlinx.serialization.json.JsonArray ?: fail("operation.requestSlots must be an array")
        } ?: kotlinx.serialization.json.JsonArray(emptyList())
        val slots = slotArray.objects("operation.requestSlots")
            .map { slot ->
                val slotReader = slot.reader("operation.requestSlot", setOf("id", "required", "type", "artifactKind"))
                val slotType = operationType(slotReader.obj("type"), manifest, module)
                val artifactKind = slotReader.string("artifactKind")
                when (slotType) {
                    is OperationTypeModel.ConfigurationRefType -> {
                        require(artifactKind.isEmpty()) { "configuration request slot must not declare artifactKind" }
                        require(!slotReader.boolean("required") || !slotType.nullable) { "required request slot must be non-null" }
                    }
                    is OperationTypeModel.ArtifactRefType -> {
                        requireId(artifactKind)
                        require(!slotReader.boolean("required") || !slotType.nullable) { "required request slot must be non-null" }
                    }
                    else -> fail("request slot type must be CONFIGURATION_REF or ARTIFACT_REF")
                }
                OperationRequestSlotModel(
                    id = requireId(slotReader.string("id")),
                    required = slotReader.boolean("required"),
                    type = slotType,
                    artifactKind = artifactKind,
                )
            }
        require(slots.map(OperationRequestSlotModel::id).toSet().size == slots.size) {
            "request slot ids must be unique"
        }
        require(surfaceId.pluginId == manifest.plugin.id)
        return OperationDeclarationModel(
            id = id,
            displayNameKey = displayNameKey,
            domains = domains.toSet(),
            requestType = requestType,
            successValueType = successValueType,
            requestSlots = slots,
        )
    }

    private fun operationType(
        value: JsonObject,
        manifest: PluginPackageManifestV2,
        module: ModuleModel,
    ): OperationTypeModel {
        val kind = value["kind"]?.asString("operationType.kind")
            ?: fail("operationType.kind is required")
        return when (kind) {
            "BUILTIN" -> value.reader(
                "builtinOperationType",
                setOf("kind", "builtin", "nullable"),
            ).let { reader ->
                OperationTypeModel.Builtin(
                    enumValue(reader.string("builtin"), "builtin operation type"),
                    reader.boolean("nullable"),
                )
            }
            "LIST" -> value.reader(
                "listOperationType",
                setOf("kind", "element", "nullable"),
            ).let { reader ->
                OperationTypeModel.ListType(
                    operationType(reader.obj("element"), manifest, module),
                    reader.boolean("nullable"),
                )
            }
            "STRING_MAP" -> value.reader(
                "stringMapOperationType",
                setOf("kind", "value", "nullable"),
            ).let { reader ->
                OperationTypeModel.StringMapType(
                    operationType(reader.obj("value"), manifest, module),
                    reader.boolean("nullable"),
                )
            }
            "PLUGIN_DTO" -> value.reader(
                "pluginDtoOperationType",
                setOf("kind", "type", "nullable"),
            ).let { reader ->
                OperationTypeModel.PluginDto(
                    pluginType(reader.obj("type"), manifest, module),
                    reader.boolean("nullable"),
                )
            }
            "CONFIGURATION_REF" -> value.reader(
                "configurationRefOperationType",
                setOf("kind", "valueType", "nullable"),
            ).let { reader ->
                OperationTypeModel.ConfigurationRefType(
                    pluginType(reader.obj("valueType"), manifest, module),
                    reader.boolean("nullable"),
                )
            }
            "ARTIFACT_REF" -> value.reader(
                "artifactRefOperationType",
                setOf("kind", "nullable"),
            ).let { reader -> OperationTypeModel.ArtifactRefType(reader.boolean("nullable")) }
            else -> fail("operation type kind is not supported: $kind")
        }
    }

    private fun pluginType(
        value: JsonObject,
        manifest: PluginPackageManifestV2,
        module: ModuleModel,
    ): PluginTypeIdModel {
        val reader = value.reader("pluginTypeId", setOf("pluginId", "moduleId", "className"))
        val pluginId = reader.id("pluginId")
        val moduleId = reader.id("moduleId")
        val className = requireClassName(reader.string("className"))
        if (pluginId == manifest.plugin.id) {
            require(manifest.modules.any { it.id == moduleId }) {
                "operation type references missing local module $moduleId"
            }
            if (moduleId != module.id) {
                require(module.dependencies.any {
                    it.pluginId == pluginId && it.moduleId == moduleId
                }) {
                    "operation type references local module $moduleId without a module dependency"
                }
            }
        } else {
            require(module.dependencies.any {
                it.pluginId == pluginId && (it.moduleId == null || it.moduleId == moduleId)
            }) {
                "operation type references $pluginId/$moduleId without a module dependency"
            }
        }
        return PluginTypeIdModel(pluginId, moduleId, className)
    }

    private fun surfaceId(value: JsonObject): OperationSurfaceIdModel {
        val reader = value.reader("operationSurfaceId", setOf("pluginId", "localId"))
        return OperationSurfaceIdModel(reader.id("pluginId"), reader.id("localId"))
    }

    private fun domainCompatible(platform: PlatformModel, domain: OperationDomainModel): Boolean =
        when (platform) {
            PlatformModel.ANDROID -> domain == OperationDomainModel.HOST ||
                domain == OperationDomainModel.SHIZUKU_SHELL
            PlatformModel.DESKTOP_LINUX,
            PlatformModel.DESKTOP_MACOS,
            PlatformModel.DESKTOP_WINDOWS,
            PlatformModel.UNIVERSAL,
            -> domain == OperationDomainModel.HOST
        }

    private fun resourceName(pluginId: String, moduleId: String, localId: String): String =
        (pluginId + "_" + moduleId + "_" + localId)
            .replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json"

    private fun decodeUtf8(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (error: Exception) {
        throw IllegalArgumentException("operation descriptor must be valid UTF-8", error)
    }

    private const val DESCRIPTOR_PREFIX = "META-INF/ghostlock/operation-descriptors/"
}
