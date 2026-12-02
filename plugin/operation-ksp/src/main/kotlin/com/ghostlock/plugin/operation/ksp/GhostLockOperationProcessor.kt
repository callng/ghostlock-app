package com.ghostlock.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.ApiFeatures
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Variance
import com.google.devtools.ksp.validate

public class GhostLockOperationProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        GhostLockOperationProcessor(environment)
}

private class GhostLockOperationProcessor(
    environment: SymbolProcessorEnvironment,
) : SymbolProcessor {
    override val apiFeatures: ApiFeatures = object : ApiFeatures {}
    private val codeGenerator: CodeGenerator = environment.codeGenerator
    private val logger: KSPLogger = environment.logger
    private val options = environment.options
    private var completed = false

    override fun process(resolver: Resolver): List<com.google.devtools.ksp.symbol.KSAnnotated> {
        if (completed) return emptyList()
        val symbols = resolver.getSymbolsWithAnnotation(SURFACE_ANNOTATION).toList()
        if (symbols.isEmpty()) {
            completed = true
            return emptyList()
        }
        val deferred = symbols.filterNot { it.validate(apiFeatures = apiFeatures) }
        if (deferred.isNotEmpty()) return deferred
        val pluginId = requiredStableOption(PLUGIN_ID_OPTION)
        val moduleId = requiredStableOption(MODULE_ID_OPTION)
        val typeResolver = OperationTypeResolver(pluginId, moduleId, options)
        var failed = false
        val models = mutableListOf<Pair<SurfaceModel, KSClassDeclaration>>()
        symbols.forEach { symbol ->
            val surface = symbol as? KSClassDeclaration
            if (surface == null) {
                logger.error("@$SURFACE_SIMPLE_NAME is only valid on interfaces", symbol)
                failed = true
                return@forEach
            }
            try {
                models += surface.toModel(pluginId, moduleId, typeResolver) to surface
            } catch (failure: ProcessingFailure) {
                logger.error(failure.message.orEmpty(), surface)
                failed = true
            }
        }
        val duplicateSurfaceIds = models.groupingBy { it.first.localId }.eachCount()
            .filterValues { it > 1 }.keys
        if (duplicateSurfaceIds.isNotEmpty()) {
            logger.error("duplicate operation surface ids: ${duplicateSurfaceIds.sorted().joinToString()}")
            failed = true
        }
        if (!failed) {
            val renderer = OperationRenderer(codeGenerator)
            models.forEach { (model, declaration) -> renderer.generate(model, declaration) }
            completed = true
        }
        return emptyList()
    }

    private fun KSClassDeclaration.toModel(
        pluginId: String,
        moduleId: String,
        typeResolver: OperationTypeResolver,
    ): SurfaceModel {
        val qualifiedName = qualifiedName?.asString()
            ?: fail("operation surface must have a qualified name")
        if (classKind != ClassKind.INTERFACE || !isPublicApi()) {
            fail("operation surface $qualifiedName must be a public interface")
        }
        if (parentDeclaration != null) fail("operation surface $qualifiedName must be top-level")
        if (typeParameters.isNotEmpty()) fail("operation surface $qualifiedName must not be generic")
        val annotation = annotations.single { it.qualifiedName() == SURFACE_ANNOTATION }
        val localId = annotation.stringArgument("localId")
        val displayNameKey = annotation.stringArgument("displayNameKey")
        requireStable(localId, "surface localId")
        requireStable(displayNameKey, "surface displayNameKey")
        val annotatedFunctions = declarations.filterIsInstance<KSFunctionDeclaration>()
            .filter { function -> function.annotations.any { it.qualifiedName() == OPERATION_ANNOTATION } }
            .toList()
        if (annotatedFunctions.isEmpty()) fail("operation surface $qualifiedName must declare an operation")
        val operations = annotatedFunctions.map { it.toModel(typeResolver) }
        val duplicateIds = operations.groupingBy(OperationModel::localId).eachCount()
            .filterValues { it > 1 }.keys
        if (duplicateIds.isNotEmpty()) fail("duplicate operation ids: ${duplicateIds.sorted().joinToString()}")
        val duplicateMethods = operations.groupingBy(OperationModel::methodName).eachCount()
            .filterValues { it > 1 }.keys
        if (duplicateMethods.isNotEmpty()) fail("annotated operation overloads are not supported: ${duplicateMethods.sorted().joinToString()}")
        return SurfaceModel(
            packageName.asString(),
            simpleName.asString(),
            qualifiedName,
            simpleName.asString() + "GhostLockOperation",
            pluginId,
            moduleId,
            localId,
            displayNameKey,
            operations.sortedBy(OperationModel::localId),
        )
    }

    private fun KSFunctionDeclaration.toModel(typeResolver: OperationTypeResolver): OperationModel {
        val owner = parentDeclaration?.qualifiedName?.asString().orEmpty()
        val name = simpleName.asString()
        if (!isPublicApi() || !isAbstract) {
            fail("operation $owner.$name must be public and abstract")
        }
        if (Modifier.SUSPEND !in modifiers) fail("operation $owner.$name must be suspend")
        if (extensionReceiver != null) fail("operation $owner.$name must not have an extension receiver")
        if (contextParameters.isNotEmpty()) fail("operation $owner.$name must not have context parameters")
        if (typeParameters.isNotEmpty()) fail("operation $owner.$name must not declare type parameters")
        val request = parameters.singleOrNull()
            ?: fail("operation $owner.$name must have exactly one request parameter")
        if (request.isVararg) fail("operation $owner.$name request must not be vararg")
        val returnType = returnType?.resolve() ?: fail("operation $owner.$name must declare a return type")
        if (returnType.nullability == Nullability.NULLABLE ||
            returnType.declaration.qualifiedName?.asString() != OUTCOME_TYPE || returnType.arguments.size != 1
        ) {
            fail("operation $owner.$name must return OperationOutcome<Result>")
        }
        val resultArgument = returnType.arguments.single()
        if (resultArgument.variance == Variance.STAR || resultArgument.type == null) {
            fail("operation $owner.$name result must be a concrete type")
        }
        val annotation = annotations.single { it.qualifiedName() == OPERATION_ANNOTATION }
        val localId = annotation.stringArgument("localId")
        val displayNameKey = annotation.stringArgument("displayNameKey")
        requireStable(localId, "operation localId")
        requireStable(displayNameKey, "operation displayNameKey")
        val domains = annotation.enumArrayArgument("domains")
        if (domains.isEmpty()) fail("operation $owner.$name must declare at least one domain")
        val requestType = request.type.resolve()
        val requestNode = typeResolver.resolve(requestType)
        return OperationModel(
            name,
            localId,
            displayNameKey,
            domains.distinct().sorted(),
            requestNode,
            requestSlots(requestType, requestNode),
            typeResolver.resolve(resultArgument.type!!.resolve()),
        )
    }

    private fun requestSlots(requestType: com.google.devtools.ksp.symbol.KSType, requestNode: TypeNode): List<RequestSlotModel> {
        val declaration = requestType.declaration as? KSClassDeclaration ?: return emptyList()
        val properties = declaration.declarations.filterIsInstance<KSPropertyDeclaration>()
            .associateBy { it.simpleName.asString() }
        val slots = (requestNode as? TypeNode.Dto)?.fields.orEmpty().mapNotNull { field ->
            val property = properties[field.name] ?: return@mapNotNull null
            val annotation = property.annotations.singleOrNull { it.qualifiedName() == REQUEST_SLOT_ANNOTATION }
                ?: return@mapNotNull null
            val id = annotation.stringArgument("id")
            requireStable(id, "request slot id")
            val required = annotation.arguments.singleOrNull { it.name?.asString() == "required" }?.value as? Boolean ?: true
            val artifactKind = annotation.arguments.singleOrNull { it.name?.asString() == "artifactKind" }?.value as? String ?: ""
            val kind = when (field.type) {
                is TypeNode.ConfigurationRefNode -> {
                    if (artifactKind.isNotEmpty()) fail("configuration request slot $id must not declare artifactKind")
                    "CONFIGURATION"
                }
                is TypeNode.ArtifactRefNode -> {
                    if (artifactKind.isBlank()) fail("artifact request slot $id must declare artifactKind")
                    requireStable(artifactKind, "request slot $id artifactKind")
                    "ARTIFACT:$artifactKind"
                }
                else -> fail("request slot $id must annotate ConfigurationRef or ArtifactRef field")
            }
            if (required && field.type.nullable) fail("required request slot $id must be non-null")
            RequestSlotModel(id, field.name, required, kind, field.type)
        }
        val duplicate = slots.groupingBy(RequestSlotModel::id).eachCount().filterValues { it > 1 }.keys
        if (duplicate.isNotEmpty()) fail("duplicate request slot ids: ${duplicate.sorted().joinToString()}")
        val annotated = properties.values.flatMap { property ->
            property.annotations.filter { it.qualifiedName() == REQUEST_SLOT_ANNOTATION }.map { property.simpleName.asString() }
        }
        if (annotated.toSet() != slots.map(RequestSlotModel::fieldName).toSet()) {
            fail("request slot annotations must match root request fields")
        }
        return slots
    }

    private fun requiredStableOption(name: String): String {
        val value = options[name] ?: throw ProcessingFailure("missing KSP option $name")
        requireStable(value, name)
        return value
    }

    private fun requireStable(value: String, name: String) {
        if (!STABLE_CODE.matches(value)) fail("$name must be a stable code")
    }

    private fun KSAnnotation.stringArgument(name: String): String = arguments
        .singleOrNull { it.name?.asString() == name }?.value as? String
        ?: fail("annotation argument $name must be a String")

    private fun KSAnnotation.enumArrayArgument(name: String): List<String> {
        val value = arguments.singleOrNull { it.name?.asString() == name }?.value as? List<*>
            ?: fail("annotation argument $name must be an enum array")
        return value.map { enumValue -> enumValue.toString().substringAfterLast('.') }
    }

    private fun KSAnnotation.qualifiedName(): String? =
        annotationType.resolve().declaration.qualifiedName?.asString()

    private fun com.google.devtools.ksp.symbol.KSDeclaration.isPublicApi(): Boolean =
        Modifier.PRIVATE !in modifiers && Modifier.PROTECTED !in modifiers && Modifier.INTERNAL !in modifiers

    private fun fail(message: String): Nothing = throw ProcessingFailure(message)

    private companion object {
        const val SURFACE_ANNOTATION = "com.ghostlock.plugin.api.v2.GhostLockOperationSurface"
        const val OPERATION_ANNOTATION = "com.ghostlock.plugin.api.v2.GhostLockOperation"
        const val REQUEST_SLOT_ANNOTATION = "com.ghostlock.plugin.api.v2.RequestSlot"
        const val OUTCOME_TYPE = "com.ghostlock.plugin.api.v2.OperationOutcome"
        const val SURFACE_SIMPLE_NAME = "GhostLockOperationSurface"
        const val PLUGIN_ID_OPTION = "ghostlock.pluginId"
        const val MODULE_ID_OPTION = "ghostlock.moduleId"
        // Canonical manifest identifier grammar: plugin-package-v2.schema.json#/$defs/id.
        val STABLE_CODE = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
    }
}
