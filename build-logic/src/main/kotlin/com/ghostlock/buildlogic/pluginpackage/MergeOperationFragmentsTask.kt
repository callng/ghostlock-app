package com.ghostlock.buildlogic.pluginpackage

import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.json.JsonMapper
import java.nio.file.Files
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class MergeOperationFragmentsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val authorDescriptorFile: RegularFileProperty

    @get:Input
    @get:Optional
    abstract val operationPluginId: Property<String>

    @get:Input
    @get:Optional
    abstract val operationModuleId: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val operationFragments: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val operationDescriptors: ConfigurableFileCollection

    @get:OutputFile
    abstract val mergedDescriptorFile: RegularFileProperty

    @TaskAction
    fun merge() {
        val output = mergedDescriptorFile.get().asFile
        Files.deleteIfExists(output.toPath())
        val authorBytes = authorDescriptorFile.get().asFile.readBytes()
        val pluginId = operationPluginId.orNull?.takeIf(String::isNotBlank)
        val moduleId = operationModuleId.orNull?.takeIf(String::isNotBlank)
        val fragments = operationFragments.files.filter { it.isFile }.sortedBy { it.name }
        val descriptors = operationDescriptors.files.filter { it.isFile }.sortedBy { it.name }
        val root = parseObject(authorBytes, "author descriptor")
        val modules = buildList {
            root.get("main")?.takeIf(JsonNode::isObject)?.let { add(it as ObjectNode) }
            root.get("content")?.takeIf(JsonNode::isArray)?.forEach { node ->
                if (node.isObject) add(node as ObjectNode)
            }
        }
        val authoredOperationExtensions = modules.flatMap { descriptorModule ->
            descriptorModule.path("extensions").takeIf(JsonNode::isArray)?.filter {
                it.path("point").textValue() == OPERATION_POINT
            }.orEmpty()
        }
        requireBuild(authoredOperationExtensions.isEmpty()) {
            "$OPERATION_POINT extensions are generated and must not be declared by the author descriptor"
        }

        if (pluginId == null && moduleId == null && fragments.isEmpty() && descriptors.isEmpty()) {
            output.parentFile.mkdirs()
            output.writeBytes(authorBytes)
            return
        }
        requireBuild(pluginId != null && moduleId != null) {
            "operationPluginId and operationModuleId are both required when generated operation files exist"
        }

        requireBuild(root.path("plugin").path("id").textValue() == pluginId) {
            "operation plugin identity does not match descriptor plugin.id: $pluginId"
        }
        val matchingModules = modules.filter { it.path("id").textValue() == moduleId }
        requireBuild(matchingModules.size == 1) {
            "operation module identity must select exactly one descriptor module: $moduleId"
        }
        val module = matchingModules.single()
        val extensions = module.get("extensions") as? ArrayNode
            ?: fail("operation module $moduleId must declare extensions[]")
        val services = module.get("services") as? ArrayNode
            ?: fail("operation module $moduleId must declare services[]")

        val descriptorByName = linkedMapOf<String, Pair<java.io.File, ObjectNode>>()
        descriptors.forEach { file ->
            val parsed = parseObject(file.readBytes(), file.name)
            requireBuild(descriptorByName.put(file.name, file to parsed) == null) {
                "duplicate generated operation descriptor filename: ${file.name}"
            }
        }
        val referencedDescriptors = linkedSetOf<String>()
        val generatedIds = linkedSetOf<String>()
        val generatedExtensions = fragments.map { file ->
            val fragment = parseObject(file.readBytes(), file.name)
            requireBuild(fragment.fieldNames().asSequence().toSet() == setOf("point", "id", "properties")) {
                "generated operation fragment has unexpected fields: ${file.name}"
            }
            requireBuild(fragment.path("point").textValue() == OPERATION_POINT) {
                "generated operation fragment has wrong point: ${file.name}"
            }
            val localId = fragment.path("id").textValue()
                ?: fail("generated operation fragment id must be a string: ${file.name}")
            requireBuild(generatedIds.add(localId)) {
                "duplicate generated operation surface: $pluginId/$localId"
            }
            val properties = fragment.get("properties") as? ObjectNode
                ?: fail("generated operation fragment properties must be an object: $pluginId/$localId")
            requireBuild(
                properties.fieldNames().asSequence().toSet() ==
                    setOf("surfaceId", "serviceInterface", "dispatcherClass", "requestEncoderClass", "descriptorResource"),
            ) { "generated operation fragment has unexpected properties: $pluginId/$localId" }
            val surfaceId = properties.get("surfaceId") as? ObjectNode
                ?: fail("generated operation fragment surfaceId must be an object: $pluginId/$localId")
            requireBuild(surfaceId.path("pluginId").textValue() == pluginId && surfaceId.path("localId").textValue() == localId) {
                "generated operation surface identity mismatch: $pluginId/$localId"
            }
            val serviceInterface = properties.path("serviceInterface").textValue()
                ?: fail("generated operation serviceInterface must be a string: $pluginId/$localId")
            val dispatcherClass = properties.path("dispatcherClass").textValue()
                ?: fail("generated operation dispatcherClass must be a string: $pluginId/$localId")
            requireBuild(dispatcherClass.isNotBlank()) {
                "generated operation dispatcherClass must not be blank: $pluginId/$localId"
            }
            val requestEncoderClass = properties.path("requestEncoderClass").textValue()
                ?: fail("generated operation requestEncoderClass must be a string: $pluginId/$localId")
            requireBuild(requestEncoderClass.isNotBlank()) {
                "generated operation requestEncoderClass must not be blank: $pluginId/$localId"
            }
            val matchingServices = services.filter {
                it.path("interfaceClass").textValue() == serviceInterface && it.path("scope").textValue() == "RUN_SESSION"
            }
            requireBuild(matchingServices.size == 1) {
                "operation surface $pluginId/$localId must match exactly one RUN_SESSION service in module $moduleId"
            }
            val descriptorResource = properties.path("descriptorResource").textValue()
                ?: fail("generated operation descriptorResource must be a string: $pluginId/$localId")
            val expectedName = resourceName(pluginId!!, moduleId!!, localId)
            requireBuild(descriptorResource == "$DESCRIPTOR_PREFIX$expectedName") {
                "generated operation descriptorResource does not match plugin/module/surface identity: $descriptorResource"
            }
            val generatedDescriptor = descriptorByName[expectedName]?.second
                ?: fail("generated operation descriptor is missing: $descriptorResource")
            requireBuild(referencedDescriptors.add(expectedName)) {
                "generated operation descriptor is referenced more than once: $descriptorResource"
            }
            requireBuild(
                generatedDescriptor.path("id").path("pluginId").textValue() == pluginId &&
                    generatedDescriptor.path("id").path("localId").textValue() == localId &&
                    generatedDescriptor.path("serviceInterface").textValue() == serviceInterface,
            ) { "generated operation descriptor identity mismatch: $descriptorResource" }
            fragment
        }
        val orphanDescriptors = descriptorByName.keys - referencedDescriptors
        requireBuild(orphanDescriptors.isEmpty()) {
            "stale generated operation descriptors: ${orphanDescriptors.sorted().joinToString()}"
        }
        generatedExtensions.sortedBy { it.path("id").textValue() }.forEach(extensions::add)

        output.parentFile.mkdirs()
        output.writeBytes(MAPPER.writeValueAsBytes(root))
    }

    private fun parseObject(bytes: ByteArray, label: String): ObjectNode = try {
        MAPPER.readTree(bytes)?.takeIf(JsonNode::isObject) as? ObjectNode
            ?: fail("$label must contain one JSON object")
    } catch (failure: GradleException) {
        throw failure
    } catch (failure: Exception) {
        fail("$label is not strict JSON: ${failure.message}", failure)
    }

    private fun resourceName(pluginId: String, moduleId: String, localId: String): String =
        (pluginId + "_" + moduleId + "_" + localId)
            .replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json"

    private fun requireBuild(condition: Boolean, message: () -> String) {
        if (!condition) fail(message())
    }

    private fun fail(message: String, cause: Throwable? = null): Nothing = throw GradleException(message, cause)

    private companion object {
        const val OPERATION_POINT = "ghostlock.operationSurface"
        const val DESCRIPTOR_PREFIX = "META-INF/ghostlock/operation-descriptors/"
        val MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build()
    }
}
