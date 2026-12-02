package com.ghostlock.plugin.operation.ksp

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeArgument
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Variance

internal class OperationTypeResolver(
    private val pluginId: String,
    private val moduleId: String,
    private val options: Map<String, String>,
) {
    private val resolving = linkedSetOf<String>()

    fun resolve(type: KSType): TypeNode {
        rejectTypeUseSerializationAnnotations(type)
        val declaration = type.declaration as? KSClassDeclaration
            ?: fail("type ${type.renderSource()} is not a concrete class")
        if (declaration.typeParameters.isNotEmpty() && declaration.qualifiedName?.asString() !in genericContainers) {
            fail("arbitrary generic type ${declaration.qualifiedName?.asString()} is not supported")
        }
        if (type.arguments.any { it.variance == Variance.STAR || it.type == null }) {
            fail("star-projected type ${type.renderSource()} is not supported")
        }
        val qualifiedName = declaration.qualifiedName?.asString()
            ?: fail("local or anonymous type ${type.renderSource()} is not supported")
        val nullable = type.nullability == Nullability.NULLABLE
        builtinKinds[qualifiedName]?.let { kind ->
            return TypeNode.Builtin(kind, nullable, type.renderSource())
        }
        return when (qualifiedName) {
            "kotlin.collections.List", "java.util.List" -> TypeNode.ListNode(
                resolve(type.singleArgument(qualifiedName)),
                nullable,
                type.renderSource(),
            )
            "kotlin.collections.Map", "java.util.Map" -> {
                val key = type.arguments.getOrNull(0)?.type?.resolve()
                    ?: fail("Map key is missing")
                rejectTypeUseSerializationAnnotations(key)
                if (key.declaration.qualifiedName?.asString() != "kotlin.String" ||
                    key.nullability == Nullability.NULLABLE
                ) {
                    fail("only non-null String map keys are supported")
                }
                val value = type.arguments.getOrNull(1)?.type?.resolve()
                    ?: fail("Map value is missing")
                TypeNode.StringMap(resolve(value), nullable, type.renderSource())
            }
            "com.ghostlock.plugin.api.v2.ConfigurationRef" -> {
                val valueType = type.singleArgument(qualifiedName)
                TypeNode.ConfigurationRefNode(
                    resolveOwner(valueType),
                    nullable,
                    type.renderSource(),
                )
            }
            "com.ghostlock.plugin.api.v2.ArtifactRef" -> TypeNode.ArtifactRefNode(
                nullable,
                type.renderSource(),
            )
            "kotlin.collections.Set", "java.util.Set" ->
                fail("Set is not supported; use List with explicit ordering")
            else -> resolveDto(type, declaration, qualifiedName, nullable)
        }
    }

    private fun resolveDto(
        type: KSType,
        declaration: KSClassDeclaration,
        qualifiedName: String,
        nullable: Boolean,
    ): TypeNode.Dto {
        requireSerializable(declaration)
        if (!resolving.add(qualifiedName)) {
            fail("recursive DTO type graph contains $qualifiedName")
        }
        try {
            val constructor = declaration.primaryConstructor
                ?: fail("serializable DTO $qualifiedName must have a primary constructor")
            rejectSerializationFileAnnotations(declaration)
            if (Modifier.PRIVATE in constructor.modifiers || Modifier.PROTECTED in constructor.modifiers ||
                Modifier.INTERNAL in constructor.modifiers
            ) {
                fail("serializable DTO $qualifiedName primary constructor must be public")
            }
            if (constructor.parameters.isEmpty()) {
                return TypeNode.Dto(resolveOwner(type), emptyList(), nullable, type.renderSource())
            }
            val properties = declaration.declarations.filterIsInstance<KSPropertyDeclaration>()
                .associateBy { it.simpleName.asString() }
            val fields = constructor.parameters.map { parameter ->
                val name = parameter.name?.asString()
                    ?: fail("DTO $qualifiedName has an unnamed constructor parameter")
                if (parameter.isVararg) fail("DTO $qualifiedName field $name must not be vararg")
                if (parameter.hasDefault) {
                    fail("DTO $qualifiedName field $name must not have a default value")
                }
                val property = properties[name]
                    ?: fail("DTO $qualifiedName constructor parameter $name must be a readable property")
                if (Modifier.PRIVATE in property.modifiers || Modifier.PROTECTED in property.modifiers) {
                    fail("DTO $qualifiedName property $name must be public")
                }
                rejectSerializationShapeAnnotations(parameter.annotations, qualifiedName, name)
                rejectSerializationShapeAnnotations(property.annotations, qualifiedName, name)
                val runDocument = (property.annotations.singleOrNull {
                    it.annotationType.resolve().declaration.qualifiedName?.asString() == RUN_DOCUMENT_ANNOTATION
                } ?: parameter.annotations.singleOrNull {
                    it.annotationType.resolve().declaration.qualifiedName?.asString() == RUN_DOCUMENT_ANNOTATION
                })?.arguments?.singleOrNull { it.name?.asString() == "fromRef" }?.value as? String
                if (runDocument != null) {
                    if (runDocument.isBlank()) fail("@RunDocument on $qualifiedName.$name must identify a ref field")
                    if (parameter.type.resolve().nullability != Nullability.NULLABLE) {
                        fail("@RunDocument field $qualifiedName.$name must be nullable")
                    }
                }
                DtoField(name, resolve(parameter.type.resolve()), runDocument)
            }
            fields.filter { it.runDocumentFromRef != null }.forEach { derived ->
                val refField = fields.singleOrNull { it.name == derived.runDocumentFromRef }
                    ?: fail("@RunDocument field $qualifiedName.${derived.name} references missing ref field ${derived.runDocumentFromRef}")
                val refType = refField.type as? TypeNode.ConfigurationRefNode
                    ?: fail("@RunDocument field $qualifiedName.${derived.name} must reference a ConfigurationRef")
                val docType = derived.type as? TypeNode.Dto
                    ?: fail("@RunDocument field $qualifiedName.${derived.name} must be a plugin DTO")
                if (refType.valueOwner != docType.owner) {
                    fail("@RunDocument field $qualifiedName.${derived.name} type owner differs from ${refField.name}")
                }
            }
            return TypeNode.Dto(resolveOwner(type), fields, nullable, type.renderSource())
        } finally {
            resolving.remove(qualifiedName)
        }
    }

    private fun resolveOwner(type: KSType): TypeOwner {
        rejectTypeUseSerializationAnnotations(type)
        val declaration = type.declaration as? KSClassDeclaration
            ?: fail("plugin-owned type ${type.renderSource()} is not a class")
        val qualifiedName = declaration.qualifiedName?.asString()
            ?: fail("plugin-owned type ${type.renderSource()} has no qualified name")
        requireSerializable(declaration)
        if (declaration.containingFile != null) {
            return TypeOwner(pluginId, moduleId, qualifiedName)
        }
        val encoded = options[TYPE_OWNER_PREFIX + qualifiedName]
            ?: fail("dependency DTO owner is ambiguous for $qualifiedName; set $TYPE_OWNER_PREFIX$qualifiedName")
        val parts = encoded.split('/')
        if (parts.size != 2 || parts.any { !stableCode.matches(it) }) {
            fail("owner for $qualifiedName must be pluginId/moduleId")
        }
        return TypeOwner(parts[0], parts[1], qualifiedName)
    }

    private fun requireSerializable(declaration: KSClassDeclaration) {
        val serializable = declaration.annotations.singleOrNull {
            it.annotationType.resolve().declaration.qualifiedName?.asString() == SERIALIZABLE
        }
        if (serializable == null) {
            fail("${declaration.qualifiedName?.asString()} must have @kotlinx.serialization.Serializable")
        }
        val customSerializer = serializable.arguments.singleOrNull { it.name?.asString() == "with" }?.value
        val customSerializerName = when (customSerializer) {
            is KSType -> customSerializer.declaration.qualifiedName?.asString()
            is KSClassDeclaration -> customSerializer.qualifiedName?.asString()
            else -> null
        }
        if (customSerializerName != null && customSerializerName !in defaultSerializerMarkers) {
            fail("${declaration.qualifiedName?.asString()} custom serializer is not supported")
        }
        rejectSerializationShapeAnnotations(
            declaration.annotations.filterNot {
                it.annotationType.resolve().declaration.qualifiedName?.asString() == SERIALIZABLE
            },
            declaration.qualifiedName?.asString().orEmpty(),
            null,
        )
    }

    private fun rejectSerializationShapeAnnotations(
        annotations: Sequence<com.google.devtools.ksp.symbol.KSAnnotation>,
        owner: String,
        field: String?,
    ) {
        val forbidden = annotations.mapNotNull {
            it.annotationType.resolve().declaration.qualifiedName?.asString()
        }.firstOrNull { it in unsupportedSerializationShapeAnnotations } ?: return
        val target = field?.let { "$owner field $it" } ?: owner
        fail("$target uses unsupported serialization shape annotation @$forbidden")
    }

    private fun rejectTypeUseSerializationAnnotations(type: KSType) {
        rejectSerializationShapeAnnotations(
            type.annotations,
            type.declaration.qualifiedName?.asString().orEmpty(),
            "type use",
        )
    }

    private fun rejectSerializationFileAnnotations(declaration: KSClassDeclaration) {
        val file = declaration.containingFile ?: return
        val forbidden = file.annotations.mapNotNull {
            it.annotationType.resolve().declaration.qualifiedName?.asString()
        }.firstOrNull { it in unsupportedSerializationFileAnnotations } ?: return
        fail("${declaration.qualifiedName?.asString()} uses unsupported serialization file annotation @$forbidden")
    }

    private fun KSType.singleArgument(owner: String): KSType = arguments.singleOrNull()?.type?.resolve()
        ?: fail("$owner must have exactly one concrete type argument")

    private fun KSType.renderSource(): String {
        val declarationName = declaration.qualifiedName?.asString()
            ?: fail("type has no qualified name")
        val renderedArguments = arguments.takeIf { it.isNotEmpty() }?.joinToString(", ", "<", ">") {
            it.renderSource()
        }.orEmpty()
        val suffix = if (nullability == Nullability.NULLABLE) "?" else ""
        return declarationName + renderedArguments + suffix
    }

    private fun KSTypeArgument.renderSource(): String = type?.resolve()?.renderSource()
        ?: fail("star-projected type is not supported")

    private fun fail(message: String): Nothing = throw ProcessingFailure(message)

    private companion object {
        const val TYPE_OWNER_PREFIX = "ghostlock.typeOwner."
        const val SERIALIZABLE = "kotlinx.serialization.Serializable"
        const val RUN_DOCUMENT_ANNOTATION = "com.ghostlock.plugin.api.v2.RunDocument"
        val stableCode = Regex("[A-Za-z0-9][A-Za-z0-9._:/-]*")
        val genericContainers = setOf(
            "kotlin.collections.List",
            "java.util.List",
            "kotlin.collections.Map",
            "java.util.Map",
            "com.ghostlock.plugin.api.v2.ConfigurationRef",
        )
        val unsupportedSerializationShapeAnnotations = setOf(
            "kotlinx.serialization.Contextual",
            "kotlinx.serialization.Polymorphic",
            "kotlinx.serialization.Serializable",
            "kotlinx.serialization.SerialName",
            "kotlinx.serialization.Transient",
        )
        val unsupportedSerializationFileAnnotations = setOf(
            "kotlinx.serialization.UseContextualSerialization",
            "kotlinx.serialization.UseSerializers",
        )
        val defaultSerializerMarkers = setOf(
            "kotlin.Nothing",
            "kotlinx.serialization.KSerializer",
        )
        val builtinKinds = mapOf(
            "kotlin.Unit" to "UNIT",
            "kotlin.Boolean" to "BOOLEAN",
            "kotlin.Byte" to "INT8",
            "kotlin.Short" to "INT16",
            "kotlin.Int" to "INT32",
            "kotlin.Long" to "INT64",
            "kotlin.UByte" to "UINT8",
            "kotlin.UShort" to "UINT16",
            "kotlin.UInt" to "UINT32",
            "kotlin.ULong" to "UINT64",
            "kotlin.Float" to "FLOAT32",
            "kotlin.Double" to "FLOAT64",
            "java.math.BigDecimal" to "DECIMAL",
            "kotlin.String" to "STRING",
            "kotlin.ByteArray" to "BYTES",
        )
    }
}
