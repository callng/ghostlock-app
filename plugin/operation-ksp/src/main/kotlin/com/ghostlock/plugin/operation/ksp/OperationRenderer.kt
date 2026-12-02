package com.ghostlock.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.symbol.KSClassDeclaration
import java.io.OutputStream

internal class OperationRenderer(
    private val codeGenerator: CodeGenerator,
) {
    fun generate(model: SurfaceModel, declaration: KSClassDeclaration) {
        val source = renderSource(model)
        codeGenerator.createNewFile(
            Dependencies(false, requireNotNull(declaration.containingFile)),
            model.packageName,
            model.generatedStem + "Generated",
        ).writeUtf8(source)
        val fragmentName = (model.pluginId + "_" + model.moduleId + "_" + model.localId)
            .replace(Regex("[^A-Za-z0-9_.-]"), "_")
        codeGenerator.createNewFile(
            Dependencies(false, requireNotNull(declaration.containingFile)),
            "META-INF.ghostlock.operations",
            fragmentName,
            "json",
        ).writeUtf8(renderFragment(model))
        codeGenerator.createNewFile(
            Dependencies(false, requireNotNull(declaration.containingFile)),
            "META-INF.ghostlock.operation-descriptors",
            fragmentName,
            "json",
        ).writeUtf8(renderDescriptorResource(model))
    }

    private fun renderSource(model: SurfaceModel): String = buildString {
        appendLine("package ${model.packageName}")
        appendLine()
        appendLine("import com.ghostlock.plugin.api.v2.*")
        appendLine()
        appendLine("private object ${model.generatedStem}Codec {")
        model.serializerOwners().forEachIndexed { index, owner ->
            appendLine("    private val serializerProof$index = ${owner.className}.serializer()")
        }
        if (model.serializerOwners().isNotEmpty()) appendLine()
        model.operations.forEachIndexed { index, operation ->
            appendLine("    fun decode$index(value: OperationValue): ${operation.request.sourceType} =")
            appendLine("        ${decode(operation.request, "value")}")
            appendLine()
            appendLine("    fun encodeRequest$index(value: ${operation.request.sourceType}): OperationValue =")
            appendLine("        ${encode(operation.request, "value")}")
            appendLine()
            appendLine("    fun collectRequestRefs$index(")
            appendLine("        value: ${operation.request.sourceType},")
            appendLine("        configurations: MutableList<ConfigurationRef<*>>,")
            appendLine("        artifacts: MutableList<ArtifactRef>,")
            appendLine("    ) {")
            append(renderRequestRefs(operation.request, "value", "        "))
            appendLine("    }")
            appendLine()
            appendLine("    fun encode$index(value: ${operation.result.sourceType}): OperationValue =")
            appendLine("        ${encode(operation.result, "value")}")
            appendLine()
            appendLine("    fun decodeResult$index(value: OperationValue): ${operation.result.sourceType} =")
            appendLine("        ${decode(operation.result, "value")}")
            appendLine()
            appendLine("    fun hydrate$index(value: ${operation.request.sourceType}, resources: RunResources): ${operation.request.sourceType} =")
            appendLine("        ${renderHydrate(operation.request, "value", "resources")}")
            appendLine()
            appendLine("    fun validateRequest$index(value: ${operation.request.sourceType}) {")
            append(renderDerivedAssertions(operation.request, "value", "        "))
            appendLine("    }")
            appendLine()
            appendLine("    fun guard$index(value: ${operation.request.sourceType}, resources: RunResources): OperationOutcome.Refused? {")
            appendLine("        val guard = RefGuard(resources)")
            append(renderGuard(operation.request, "value", "        "))
            appendLine("        return guard.validate()")
            appendLine("    }")
            appendLine()
        }
        appendLine("    private class RefGuard(private val resources: RunResources) {")
        appendLine("        private data class SeenConfiguration(")
        appendLine("            val ref: ConfigurationRef<*>,")
        appendLine("            val typeId: ConfigurationTypeId,")
        appendLine("            val digest: String,")
        appendLine("            val expected: PluginTypeId,")
        appendLine("        )")
        appendLine("        private val configurations = linkedMapOf<ConfigurationRecordId, SeenConfiguration>()")
        appendLine("        private val artifacts = linkedMapOf<String, ArtifactRef>()")
        appendLine("        private var typeConflict: OperationOutcome.Refused? = null")
        appendLine("        private var digestConflict: OperationOutcome.Refused? = null")
        appendLine()
        appendLine("        fun configuration(ref: ConfigurationRef<*>, expected: PluginTypeId) {")
        appendLine("            val seen = SeenConfiguration(ref, ref.typeId, ref.payloadDigest, expected)")
        appendLine("            val prior = configurations.putIfAbsent(ref.recordId, seen)")
        appendLine("            if (prior != null) {")
        appendLine("                when {")
        appendLine("                    prior.typeId != seen.typeId || prior.expected != seen.expected ->")
        appendLine("                        recordTypeConflict(\"resource.configuration.type-mismatch\")")
        appendLine("                    prior.digest != seen.digest ->")
        appendLine("                        recordDigestConflict(\"resource.configuration.digest-mismatch\")")
        appendLine("                }")
        appendLine("            }")
        appendLine("        }")
        appendLine()
        appendLine("        fun artifact(ref: ArtifactRef) {")
        appendLine("            val prior = artifacts.putIfAbsent(ref.id, ref)")
        appendLine("            if (prior != null) {")
        appendLine("                when {")
        appendLine("                    prior.kind != ref.kind -> recordTypeConflict(\"resource.artifact.type-mismatch\")")
        appendLine("                    prior.digest != ref.digest -> recordDigestConflict(\"resource.artifact.digest-mismatch\")")
        appendLine("                }")
        appendLine("            }")
        appendLine("        }")
        appendLine()
        appendLine("        fun validate(): OperationOutcome.Refused? {")
        appendLine("            typeConflict?.let { return it }")
        appendLine("            digestConflict?.let { return it }")
        appendLine("            var membershipTypeMismatch: OperationOutcome.Refused? = null")
        appendLine("            var membershipRevisionMismatch: OperationOutcome.Refused? = null")
        appendLine("            var membershipDigestMismatch: OperationOutcome.Refused? = null")
        appendLine("            var membershipMissing: OperationOutcome.Refused? = null")
        appendLine("            fun record(status: FrozenRefStatus, kind: String) {")
        appendLine("                when (status) {")
        appendLine("                    FrozenRefStatus.MATCH -> Unit")
        appendLine("                    FrozenRefStatus.MISSING -> if (membershipMissing == null) {")
        appendLine("                        membershipMissing = refused(\"resource.${'$'}kind.missing\")")
        appendLine("                    }")
        appendLine("                    FrozenRefStatus.TYPE_MISMATCH -> if (membershipTypeMismatch == null) {")
        appendLine("                        membershipTypeMismatch = refused(\"resource.${'$'}kind.type-mismatch\")")
        appendLine("                    }")
        appendLine("                    FrozenRefStatus.REVISION_MISMATCH -> if (membershipRevisionMismatch == null) {")
        appendLine("                        membershipRevisionMismatch = refused(\"resource.${'$'}kind.revision-mismatch\")")
        appendLine("                    }")
        appendLine("                    FrozenRefStatus.DIGEST_MISMATCH -> if (membershipDigestMismatch == null) {")
        appendLine("                        membershipDigestMismatch = refused(\"resource.${'$'}kind.digest-mismatch\")")
        appendLine("                    }")
        appendLine("                }")
        appendLine("            }")
        appendLine("            configurations.values.forEach { seen ->")
        appendLine("                record(resources.checkConfiguration(seen.ref, seen.expected), \"configuration\")")
        appendLine("            }")
        appendLine("            artifacts.values.forEach { ref ->")
        appendLine("                record(resources.checkArtifact(ref), \"artifact\")")
        appendLine("            }")
        appendLine("            return membershipTypeMismatch ?: membershipRevisionMismatch ?: membershipDigestMismatch ?: membershipMissing")
        appendLine("        }")
        appendLine()
        appendLine("        private fun recordTypeConflict(code: String) {")
        appendLine("            if (typeConflict == null) typeConflict = refused(code)")
        appendLine("        }")
        appendLine()
        appendLine("        private fun recordDigestConflict(code: String) {")
        appendLine("            if (digestConflict == null) digestConflict = refused(code)")
        appendLine("        }")
        appendLine()
        appendLine("        private fun refused(code: String) = OperationOutcome.Refused(code, code)")
        appendLine("    }")
        appendLine()
        appendLine("    private fun objectValue(value: OperationValue): Map<String, OperationValue> =")
        appendLine("        (value as? OperationValue.ObjectValue)?.value")
        appendLine("            ?: throw IllegalArgumentException(\"expected object value\")")
        appendLine("    private fun listValue(value: OperationValue): List<OperationValue> =")
        appendLine("        (value as? OperationValue.ListValue)?.value")
        appendLine("            ?: throw IllegalArgumentException(\"expected list value\")")
        appendLine("    private fun stringValue(value: OperationValue): String =")
        appendLine("        (value as? OperationValue.StringValue)?.value")
        appendLine("            ?: throw IllegalArgumentException(\"expected string value\")")
        appendLine("    private fun signedValue(value: OperationValue): Long =")
        appendLine("        (value as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toLongOrNull()")
        appendLine("            ?: throw IllegalArgumentException(\"expected signed integer value\")")
        appendLine("    private fun unsignedValue(value: OperationValue): ULong =")
        appendLine("        (value as? OperationValue.UnsignedIntegerValue)?.canonicalDecimal?.toULongOrNull()")
        appendLine("            ?: throw IllegalArgumentException(\"expected unsigned integer value\")")
        appendLine("    private fun decimalValue(value: OperationValue): java.math.BigDecimal =")
        appendLine("        (value as? OperationValue.DecimalValue)?.canonicalDecimal?.toBigDecimalOrNull()")
        appendLine("            ?: throw IllegalArgumentException(\"expected decimal value\")")
        appendLine("    private fun canonicalDecimal(value: java.math.BigDecimal): String {")
        appendLine("        val normalized = value.stripTrailingZeros()")
        appendLine("        return if (normalized.signum() == 0) \"0\" else normalized.toPlainString()")
        appendLine("    }")
        appendLine("}")
        appendLine()
        appendLine("private object ${model.generatedStem}Descriptor {")
        appendLine("    val value = OperationSurfaceDescriptor(")
        appendLine("        OperationSurfaceId(${quote(model.pluginId)}, ${quote(model.localId)}),")
        appendLine("        ${quote(model.displayNameKey)},")
        appendLine("        ${quote(model.qualifiedInterfaceName)},")
        appendLine("        listOf(")
        model.operations.forEach { operation ->
            appendLine("            OperationDescriptor(")
            appendLine("                OperationRef(OperationSurfaceId(${quote(model.pluginId)}, ${quote(model.localId)}), OperationId(${quote(operation.localId)})),")
            appendLine("                ${quote(operation.displayNameKey)},")
            appendLine("                ${descriptor(operation.request)},")
            appendLine("                ${descriptor(operation.result)},")
            appendLine("                setOf(${operation.domains.joinToString { "ExecutionDomain.$it" }}),")
            appendLine("                listOf(")
            operation.requestSlots.forEach { slot ->
                val artifactKind = if (slot.kind.startsWith("ARTIFACT:")) quote(slot.kind.substringAfter(':')) else quote("")
                appendLine("                    RequestSlotDescriptor(${quote(slot.id)}, ${slot.required}, ${descriptor(slot.type)}, $artifactKind),")
            }
            appendLine("                ),")
            appendLine("            ),")
        }
        appendLine("        ),")
        appendLine("    )")
        appendLine("}")
        appendLine()
        appendLine("public class ${model.generatedStem}RequestEncoder : OperationRequestEncoder {")
        appendLine("    override val descriptor: OperationSurfaceDescriptor = ${model.generatedStem}Descriptor.value")
        appendLine()
        appendLine("    override fun encode(operation: OperationRef, request: Any): EncodedOperationRequest {")
        appendLine("        require(operation.surfaceId == descriptor.id) { \"operation surface mismatch\" }")
        appendLine("        return when (operation.operationId.localId) {")
        model.operations.forEachIndexed { index, operation ->
            appendLine("            ${quote(operation.localId)} -> encode$index(operation, request)")
        }
        appendLine("            else -> throw IllegalArgumentException(\"operation is not declared\")")
        appendLine("        }")
        appendLine("    }")
        appendLine()
        appendLine("    override fun client(operation: OperationRef): OperationClient<*, *>? {")
        appendLine("        if (operation.surfaceId != descriptor.id) return null")
        appendLine("        return when (operation.operationId.localId) {")
        model.operations.forEachIndexed { index, operation ->
            appendLine("            ${quote(operation.localId)} -> object : OperationClient<${operation.request.sourceType}, ${operation.result.sourceType}> {")
            appendLine("                override val ref = OperationRef(descriptor.id, OperationId(${quote(operation.localId)}))")
            appendLine("                override fun encode(request: ${operation.request.sourceType}) = this@${model.generatedStem}RequestEncoder.encode(ref, request)")
            appendLine("                override fun decode(result: OperationCallResult): OperationOutcome<${operation.result.sourceType}> = when (result) {")
            appendLine("                    is OperationOutcome.Completed -> try {")
            appendLine("                        OperationOutcome.Completed(${model.generatedStem}Codec.decodeResult$index(result.value), result.effect)")
            appendLine("                    } catch (failure: RuntimeException) {")
            appendLine("                        OperationOutcome.Unknown(\"operation.result.invalid\", \"operation result is invalid\", ExternalEffectState.UNKNOWN)")
            appendLine("                    }")
            appendLine("                    is OperationOutcome.Refused -> result")
            appendLine("                    is OperationOutcome.Failed -> result")
            appendLine("                    is OperationOutcome.Cancelled -> result")
            appendLine("                    is OperationOutcome.Unknown -> result")
            appendLine("                }")
            appendLine("            }")
        }
        appendLine("            else -> null")
        appendLine("        }")
        appendLine("    }")
        appendLine()
        appendLine("    override fun requestBinder(operation: OperationRef): RootRequestBinder<*>? {")
        appendLine("        if (operation.surfaceId != descriptor.id) return null")
        appendLine("        return when (operation.operationId.localId) {")
        model.operations.forEachIndexed { index, operation ->
            appendLine("            ${quote(operation.localId)} -> object : RootRequestBinder<${operation.request.sourceType}> {")
            appendLine("                override fun encode(request: ${operation.request.sourceType}) = this@${model.generatedStem}RequestEncoder.encode(operation, request)")
            appendLine("                override fun hydrate(request: ${operation.request.sourceType}, resources: RunResources) = ${model.generatedStem}Codec.hydrate$index(request, resources)")
            appendLine("            }")
        }
        appendLine("            else -> null")
        appendLine("        }")
        appendLine("    }")
        model.operations.forEachIndexed { index, operation ->
            appendLine()
            appendLine("    private fun encode$index(operation: OperationRef, request: Any): EncodedOperationRequest {")
            val exactRequestClass = (operation.request as? TypeNode.Dto)?.owner?.className
            if (exactRequestClass != null) {
                appendLine("        require(request.javaClass == $exactRequestClass::class.java) { \"operation request class mismatch\" }")
                appendLine("        val typed = request as $exactRequestClass")
            } else {
                appendLine("        val typed = request as? ${operation.request.sourceType}")
                appendLine("            ?: throw IllegalArgumentException(\"operation request class mismatch\")")
            }
            appendLine("        ${model.generatedStem}Codec.validateRequest$index(typed)")
            appendLine("        val configurations = mutableListOf<ConfigurationRef<*>>();")
            appendLine("        val artifacts = mutableListOf<ArtifactRef>();")
            appendLine("        ${model.generatedStem}Codec.collectRequestRefs$index(typed, configurations, artifacts)")
            appendLine("        return EncodedOperationRequest(")
            appendLine("            operation,")
            appendLine("            ${model.generatedStem}Codec.encodeRequest$index(typed),")
            appendLine("            configurations,")
            appendLine("            artifacts,")
            appendLine("        )")
            appendLine("    }")
        }
        appendLine("}")
        appendLine()
        appendLine("public class ${model.generatedStem}Dispatcher(")
        appendLine("    private val resources: RunResources,")
        appendLine("    private val serviceProvider: () -> ${model.qualifiedInterfaceName},")
        appendLine(") : OperationDispatcher {")
        appendLine("    override val descriptor: OperationSurfaceDescriptor = ${model.generatedStem}Descriptor.value")
        appendLine()
        appendLine("    override suspend fun invoke(call: OperationCall): OperationCallResult {")
        appendLine("        if (call.ref.surfaceId != descriptor.id) {")
        appendLine("            return OperationOutcome.Refused(\"operation.surface.mismatch\", \"operation surface mismatch\")")
        appendLine("        }")
        appendLine("        return when (call.ref.operationId.localId) {")
        model.operations.forEachIndexed { index, operation ->
            appendLine("            ${quote(operation.localId)} -> invoke$index(call.request)")
        }
        appendLine("            else -> OperationOutcome.Refused(\"operation.missing\", \"operation is not declared\")")
        appendLine("        }")
        appendLine("    }")
        model.operations.forEachIndexed { index, operation ->
            appendLine()
            appendLine("    private suspend fun invoke$index(value: OperationValue): OperationCallResult {")
            appendLine("        if (resources.executionDomain !in setOf(${operation.domains.joinToString { "ExecutionDomain.$it" }})) {")
            appendLine("            return OperationOutcome.Refused(\"operation.domain.mismatch\", \"operation is unavailable in this execution domain\")")
            appendLine("        }")
            appendLine("        val request = try {")
            appendLine("            ${model.generatedStem}Codec.decode$index(value)")
            appendLine("        } catch (failure: RuntimeException) {")
            appendLine("            return OperationOutcome.Refused(\"operation.request.invalid\", \"operation request is invalid\")")
            appendLine("        }")
            appendLine("        ${model.generatedStem}Codec.guard$index(request, resources)?.let { return it }")
            appendLine("        val hydrated = try {")
            appendLine("            ${model.generatedStem}Codec.hydrate$index(request, resources)")
            appendLine("        } catch (failure: RuntimeException) {")
            appendLine("            return OperationOutcome.Refused(\"operation.request.resource-invalid\", \"operation request resources are invalid\")")
            appendLine("        }")
            appendLine("        return try {")
            appendLine("            when (val outcome = serviceProvider().`${operation.methodName}`(hydrated)) {")
            appendLine("                is OperationOutcome.Completed -> OperationOutcome.Completed(")
            appendLine("                    ${model.generatedStem}Codec.encode$index(outcome.value),")
            appendLine("                    outcome.effect,")
            appendLine("                )")
            appendLine("                is OperationOutcome.Refused -> outcome")
            appendLine("                is OperationOutcome.Failed -> outcome")
            appendLine("                is OperationOutcome.Cancelled -> outcome")
            appendLine("                is OperationOutcome.Unknown -> outcome")
            appendLine("            }")
            appendLine("        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {")
            appendLine("            OperationOutcome.Cancelled(ExternalEffectState.UNKNOWN)")
            appendLine("        } catch (failure: Throwable) {")
            appendLine("            OperationOutcome.Unknown(\"operation.failure\", \"operation invocation failed\", ExternalEffectState.UNKNOWN)")
            appendLine("        }")
            appendLine("    }")
        }
        appendLine("}")
    }

    private fun decode(type: TypeNode, expression: String): String = if (type.nullable) {
        "if ($expression === OperationValue.Null) null else ${decodeNonNull(type, expression)}"
    } else {
        decodeNonNull(type, expression)
    }

    private fun decodeNonNull(type: TypeNode, expression: String): String = when (type) {
        is TypeNode.Builtin -> when (type.kind) {
            "UNIT" -> "if (($expression as? OperationValue.ObjectValue)?.value?.isEmpty() == true) Unit else throw IllegalArgumentException(\"expected unit value\")"
            "BOOLEAN" -> "(($expression as? OperationValue.BooleanValue)?.value ?: throw IllegalArgumentException(\"expected boolean value\"))"
            "INT8" -> "signedValue($expression).also { require(it in Byte.MIN_VALUE..Byte.MAX_VALUE) }.toByte()"
            "INT16" -> "signedValue($expression).also { require(it in Short.MIN_VALUE..Short.MAX_VALUE) }.toShort()"
            "INT32" -> "signedValue($expression).also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) }.toInt()"
            "INT64" -> "signedValue($expression)"
            "UINT8" -> "unsignedValue($expression).also { require(it <= UByte.MAX_VALUE) }.toUByte()"
            "UINT16" -> "unsignedValue($expression).also { require(it <= UShort.MAX_VALUE) }.toUShort()"
            "UINT32" -> "unsignedValue($expression).also { require(it <= UInt.MAX_VALUE) }.toUInt()"
            "UINT64" -> "unsignedValue($expression)"
            "FLOAT32" -> "decimalValue($expression).toFloat().also { require(it.isFinite()) }"
            "FLOAT64" -> "decimalValue($expression).toDouble().also { require(it.isFinite()) }"
            "DECIMAL" -> "decimalValue($expression)"
            "STRING" -> "stringValue($expression)"
            "BYTES" -> "(($expression as? OperationValue.BytesValue)?.value ?: throw IllegalArgumentException(\"expected bytes value\"))"
            else -> error("unsupported builtin ${type.kind}")
        }
        is TypeNode.ListNode -> "listValue($expression).map { item -> ${decode(type.element, "item")} }"
        is TypeNode.StringMap -> "objectValue($expression).mapValues { (_, item) -> ${decode(type.value, "item")} }"
        is TypeNode.Dto -> {
            val args = type.fields.joinToString(", ") { field ->
                if (field.runDocumentFromRef != null) return@joinToString "`${field.name}` = null"
                val fieldValue = "objectValue($expression).getValue(${quote(field.name)})"
                "`${field.name}` = ${decode(field.type, fieldValue)}"
            }
            "${type.owner.className}($args)"
        }
        is TypeNode.ConfigurationRefNode ->
            "objectValue($expression).let { fields -> ConfigurationRef<${type.valueOwner.className}>(" +
                "ConfigurationRecordId(stringValue(fields.getValue(\"recordId\"))), " +
                "ConfigurationTypeId(stringValue(fields.getValue(\"ownerPluginId\")), stringValue(fields.getValue(\"typeLocalId\"))), " +
                "stringValue(fields.getValue(\"payloadDigest\")), signedValue(fields.getValue(\"revision\"))) }"
        is TypeNode.ArtifactRefNode ->
            "objectValue($expression).let { fields -> ArtifactRef(" +
                "stringValue(fields.getValue(\"id\")), stringValue(fields.getValue(\"kind\")), " +
                "stringValue(fields.getValue(\"digest\"))) }"
    }

    private fun encode(type: TypeNode, expression: String): String = if (type.nullable) {
        "if ($expression == null) OperationValue.Null else ${encodeNonNull(type, expression)}"
    } else {
        encodeNonNull(type, expression)
    }

    private fun renderHydrate(type: TypeNode, expression: String, resources: String): String {
        if (!containsRunDocument(type)) return expression
        if (type.nullable) {
            val nonNull = when (type) {
                is TypeNode.ListNode -> type.copy(nullable = false)
                is TypeNode.StringMap -> type.copy(nullable = false)
                is TypeNode.Dto -> type.copy(nullable = false)
                is TypeNode.Builtin, is TypeNode.ConfigurationRefNode, is TypeNode.ArtifactRefNode -> return expression
            }
            return "($expression)?.let { hydrateValue -> ${renderHydrateNonNull(nonNull, "hydrateValue", resources)} }"
        }
        return renderHydrateNonNull(type, expression, resources)
    }

    private fun renderHydrateNonNull(type: TypeNode, expression: String, resources: String): String = when (type) {
        is TypeNode.Dto -> {
            val args = type.fields.joinToString(", ") { field ->
                val value = if (field.runDocumentFromRef == null) {
                    renderHydrate(field.type, "$expression.`${field.name}`", resources)
                } else {
                    val refField = type.fields.single { it.name == field.runDocumentFromRef }
                    val ref = "$expression.`${refField.name}`"
                    if (refField.type.nullable) "$ref?.let { $resources.configuration(it) }"
                    else "$resources.configuration($ref)"
                }
                "`${field.name}` = $value"
            }
            "${type.owner.className}($args)"
        }
        is TypeNode.ListNode -> "$expression.map { hydrateItem -> ${renderHydrate(type.element, "hydrateItem", resources)} }"
        is TypeNode.StringMap -> "$expression.mapValues { (_, hydrateItem) -> ${renderHydrate(type.value, "hydrateItem", resources)} }"
        is TypeNode.Builtin, is TypeNode.ConfigurationRefNode, is TypeNode.ArtifactRefNode -> expression
    }

    private fun containsRunDocument(type: TypeNode): Boolean = when (type) {
        is TypeNode.Dto -> type.fields.any { field ->
            if (field.runDocumentFromRef != null) true else containsRunDocument(field.type)
        }
        is TypeNode.ListNode -> containsRunDocument(type.element)
        is TypeNode.StringMap -> containsRunDocument(type.value)
        is TypeNode.Builtin, is TypeNode.ConfigurationRefNode, is TypeNode.ArtifactRefNode -> false
    }

    private fun renderDerivedAssertions(type: TypeNode, expression: String, indent: String): String = buildString {
        if (type is TypeNode.Dto && type.nullable) {
            appendLine("${indent}$expression?.let { derivedValue ->")
            append(renderDerivedAssertions(type.copy(nullable = false), "derivedValue", "$indent    "))
            appendLine("$indent}")
        } else when (type) {
            is TypeNode.Dto -> type.fields.forEach { field ->
                if (field.runDocumentFromRef != null) {
                    appendLine("${indent}require($expression.`${field.name}` == null) { \"@RunDocument fields are derived at run admission\" }")
                } else {
                    append(renderDerivedAssertions(field.type, "$expression.`${field.name}`", indent))
                }
            }
            is TypeNode.ListNode -> {
                val loop = if (type.nullable) "$expression?.forEach" else "$expression.forEach"
                appendLine("${indent}$loop { derivedItem ->")
                append(renderDerivedAssertions(type.element, "derivedItem", "$indent    "))
                appendLine("$indent}")
            }
            is TypeNode.StringMap -> {
                val loop = if (type.nullable) "$expression?.values?.forEach" else "$expression.values.forEach"
                appendLine("${indent}$loop { derivedItem ->")
                append(renderDerivedAssertions(type.value, "derivedItem", "$indent    "))
                appendLine("$indent}")
            }
            is TypeNode.Builtin, is TypeNode.ConfigurationRefNode, is TypeNode.ArtifactRefNode -> Unit
        }
    }

    private fun encodeNonNull(type: TypeNode, expression: String): String = when (type) {
        is TypeNode.Builtin -> when (type.kind) {
            "UNIT" -> "OperationValue.ObjectValue(emptyMap())"
            "BOOLEAN" -> "OperationValue.BooleanValue($expression)"
            "INT8", "INT16", "INT32", "INT64" -> "OperationValue.SignedIntegerValue($expression.toString())"
            "UINT8", "UINT16", "UINT32", "UINT64" -> "OperationValue.UnsignedIntegerValue($expression.toString())"
            "FLOAT32", "FLOAT64" -> "OperationValue.DecimalValue(canonicalDecimal(java.math.BigDecimal($expression.toString())))"
            "DECIMAL" -> "OperationValue.DecimalValue(canonicalDecimal($expression))"
            "STRING" -> "OperationValue.StringValue($expression)"
            "BYTES" -> "OperationValue.BytesValue($expression)"
            else -> error("unsupported builtin ${type.kind}")
        }
        is TypeNode.ListNode -> "OperationValue.ListValue($expression.map { item -> ${encode(type.element, "item")} })"
        is TypeNode.StringMap -> "OperationValue.ObjectValue($expression.mapValues { (_, item) -> ${encode(type.value, "item")} })"
        is TypeNode.Dto -> "OperationValue.ObjectValue(linkedMapOf(" +
            type.fields.filter { it.runDocumentFromRef == null }.joinToString(", ") { field ->
                "${quote(field.name)} to ${encode(field.type, "$expression.`${field.name}`")}"
            } + "))"
        is TypeNode.ConfigurationRefNode -> "OperationValue.ObjectValue(linkedMapOf(" +
            "\"recordId\" to OperationValue.StringValue($expression.recordId.value), " +
            "\"ownerPluginId\" to OperationValue.StringValue($expression.typeId.ownerPluginId), " +
            "\"typeLocalId\" to OperationValue.StringValue($expression.typeId.localId), " +
            "\"payloadDigest\" to OperationValue.StringValue($expression.payloadDigest), " +
            "\"revision\" to OperationValue.SignedIntegerValue($expression.revision.toString())))"
        is TypeNode.ArtifactRefNode -> "OperationValue.ObjectValue(linkedMapOf(" +
            "\"id\" to OperationValue.StringValue($expression.id), " +
            "\"kind\" to OperationValue.StringValue($expression.kind), " +
            "\"digest\" to OperationValue.StringValue($expression.digest)))"
    }

    private fun renderGuard(type: TypeNode, expression: String, indent: String): String = buildString {
        renderGuardInto(type, expression, indent, this, intArrayOf(0))
    }

    private fun renderRequestRefs(type: TypeNode, expression: String, indent: String): String = buildString {
        renderRequestRefsInto(type, expression, indent, this, intArrayOf(0))
    }

    private fun renderRequestRefsInto(
        type: TypeNode,
        expression: String,
        indent: String,
        output: StringBuilder,
        counter: IntArray,
    ) {
        if (type.nullable) {
            val local = "requestRefValue${counter[0]++}"
            output.appendLine("$indent$expression?.let { $local ->")
            renderRequestRefsNonNull(type, local, indent + "    ", output, counter)
            output.appendLine("$indent}")
        } else {
            renderRequestRefsNonNull(type, expression, indent, output, counter)
        }
    }

    private fun renderRequestRefsNonNull(
        type: TypeNode,
        expression: String,
        indent: String,
        output: StringBuilder,
        counter: IntArray,
    ) {
        when (type) {
            is TypeNode.Builtin -> Unit
            is TypeNode.ConfigurationRefNode -> output.appendLine("${indent}configurations += $expression")
            is TypeNode.ArtifactRefNode -> output.appendLine("${indent}artifacts += $expression")
            is TypeNode.Dto -> type.fields.filter { it.runDocumentFromRef == null }.forEach { field ->
                renderRequestRefsInto(field.type, "$expression.`${field.name}`", indent, output, counter)
            }
            is TypeNode.ListNode -> {
                val local = "requestRefItem${counter[0]++}"
                output.appendLine("$indent$expression.forEach { $local ->")
                renderRequestRefsInto(type.element, local, indent + "    ", output, counter)
                output.appendLine("$indent}")
            }
            is TypeNode.StringMap -> {
                val local = "requestRefItem${counter[0]++}"
                output.appendLine("$indent$expression.values.forEach { $local ->")
                renderRequestRefsInto(type.value, local, indent + "    ", output, counter)
                output.appendLine("$indent}")
            }
        }
    }

    private fun renderGuardInto(
        type: TypeNode,
        expression: String,
        indent: String,
        output: StringBuilder,
        counter: IntArray,
    ) {
        if (type.nullable) {
            val local = "guardValue${counter[0]++}"
            output.appendLine("$indent$expression?.let { $local ->")
            renderGuardNonNull(type, local, indent + "    ", output, counter)
            output.appendLine("$indent}")
        } else {
            renderGuardNonNull(type, expression, indent, output, counter)
        }
    }

    private fun renderGuardNonNull(
        type: TypeNode,
        expression: String,
        indent: String,
        output: StringBuilder,
        counter: IntArray,
    ) {
        when (type) {
            is TypeNode.Builtin -> Unit
            is TypeNode.ConfigurationRefNode -> output.appendLine(
                "${indent}guard.configuration($expression, ${pluginTypeId(type.valueOwner)})",
            )
            is TypeNode.ArtifactRefNode -> output.appendLine("${indent}guard.artifact($expression)")
            is TypeNode.Dto -> type.fields.filter { it.runDocumentFromRef == null }.forEach { field ->
                renderGuardInto(field.type, "$expression.`${field.name}`", indent, output, counter)
            }
            is TypeNode.ListNode -> {
                val local = "guardItem${counter[0]++}"
                output.appendLine("$indent$expression.forEach { $local ->")
                renderGuardInto(type.element, local, indent + "    ", output, counter)
                output.appendLine("$indent}")
            }
            is TypeNode.StringMap -> {
                val local = "guardItem${counter[0]++}"
                output.appendLine("$indent$expression.values.forEach { $local ->")
                renderGuardInto(type.value, local, indent + "    ", output, counter)
                output.appendLine("$indent}")
            }
        }
    }

    private fun descriptor(type: TypeNode): String = when (type) {
        is TypeNode.Builtin -> "OperationType.Builtin(BuiltinOperationType.${type.kind}, ${type.nullable})"
        is TypeNode.ListNode -> "OperationType.ListType(${descriptor(type.element)}, ${type.nullable})"
        is TypeNode.StringMap -> "OperationType.StringMapType(${descriptor(type.value)}, ${type.nullable})"
        is TypeNode.Dto -> "OperationType.PluginDto(${pluginTypeId(type.owner)}, ${type.nullable})"
        is TypeNode.ConfigurationRefNode ->
            "OperationType.ConfigurationRefType(${pluginTypeId(type.valueOwner)}, ${type.nullable})"
        is TypeNode.ArtifactRefNode -> "OperationType.ArtifactRefType(${type.nullable})"
    }

    private fun pluginTypeId(owner: TypeOwner): String =
        "PluginTypeId(${quote(owner.pluginId)}, ${quote(owner.moduleId)}, ${quote(owner.className)})"

    private fun renderFragment(model: SurfaceModel): String = buildString {
        val resourceName = resourceName(model)
        append('{')
        append("\"point\":\"ghostlock.operationSurface\",")
        append("\"id\":${json(model.localId)},")
        append("\"properties\":{")
        append("\"surfaceId\":{\"pluginId\":${json(model.pluginId)},\"localId\":${json(model.localId)}},")
        append("\"serviceInterface\":${json(model.qualifiedInterfaceName)},")
        append("\"dispatcherClass\":${json(model.packageName + "." + model.generatedStem + "Dispatcher")},")
        append("\"requestEncoderClass\":${json(model.packageName + "." + model.generatedStem + "RequestEncoder")},")
        append("\"descriptorResource\":${json("META-INF/ghostlock/operation-descriptors/$resourceName.json")}")
        append("}}\n")
    }

    private fun renderDescriptorResource(model: SurfaceModel): String = buildString {
        append('{')
        append("\"id\":{\"pluginId\":${json(model.pluginId)},\"localId\":${json(model.localId)}},")
        append("\"displayNameKey\":${json(model.displayNameKey)},")
        append("\"serviceInterface\":${json(model.qualifiedInterfaceName)},")
        append("\"operations\":[")
        model.operations.forEachIndexed { index, operation ->
            if (index > 0) append(',')
            append('{')
            append("\"id\":${json(operation.localId)},")
            append("\"displayNameKey\":${json(operation.displayNameKey)},")
            append("\"domains\":[${operation.domains.joinToString { json(it) }}],")
            append("\"requestType\":${jsonType(operation.request)},")
            append("\"successValueType\":${jsonType(operation.result)}")
            if (operation.requestSlots.isNotEmpty()) {
                append(',')
                append("\"requestSlots\":[")
                operation.requestSlots.forEachIndexed { slotIndex, slot ->
                    if (slotIndex > 0) append(',')
                    val artifactKind = if (slot.kind.startsWith("ARTIFACT:")) slot.kind.substringAfter(':') else ""
                    append("{\"id\":${json(slot.id)},\"required\":${slot.required},\"type\":${jsonType(slot.type)},\"artifactKind\":${json(artifactKind)}}")
                }
                append(']')
            }
            append('}')
        }
        append("]}\n")
    }

    private fun resourceName(model: SurfaceModel): String =
        (model.pluginId + "_" + model.moduleId + "_" + model.localId)
            .replace(Regex("[^A-Za-z0-9_.-]"), "_")

    private fun SurfaceModel.serializerOwners(): List<TypeOwner> = operations
        .flatMap { operation -> operation.request.serializerOwners() + operation.result.serializerOwners() }
        .distinctBy { it.className }

    private fun TypeNode.serializerOwners(): List<TypeOwner> = when (this) {
        is TypeNode.Builtin, is TypeNode.ArtifactRefNode -> emptyList()
        is TypeNode.ListNode -> element.serializerOwners()
        is TypeNode.StringMap -> value.serializerOwners()
        is TypeNode.ConfigurationRefNode -> listOf(valueOwner)
        is TypeNode.Dto -> listOf(owner) + fields.flatMap { it.type.serializerOwners() }
    }

    private fun jsonType(type: TypeNode): String = when (type) {
        is TypeNode.Builtin -> "{\"kind\":\"BUILTIN\",\"builtin\":${json(type.kind)},\"nullable\":${type.nullable}}"
        is TypeNode.ListNode -> "{\"kind\":\"LIST\",\"element\":${jsonType(type.element)},\"nullable\":${type.nullable}}"
        is TypeNode.StringMap -> "{\"kind\":\"STRING_MAP\",\"value\":${jsonType(type.value)},\"nullable\":${type.nullable}}"
        is TypeNode.Dto -> "{\"kind\":\"PLUGIN_DTO\",\"type\":${jsonOwner(type.owner)},\"nullable\":${type.nullable}}"
        is TypeNode.ConfigurationRefNode ->
            "{\"kind\":\"CONFIGURATION_REF\",\"valueType\":${jsonOwner(type.valueOwner)},\"nullable\":${type.nullable}}"
        is TypeNode.ArtifactRefNode -> "{\"kind\":\"ARTIFACT_REF\",\"nullable\":${type.nullable}}"
    }

    private fun jsonOwner(owner: TypeOwner): String =
        "{\"pluginId\":${json(owner.pluginId)},\"moduleId\":${json(owner.moduleId)},\"className\":${json(owner.className)}}"

    private fun quote(value: String): String = json(value)

    private fun json(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character.code < 0x20) append("\\u%04x".format(character.code)) else append(character)
            }
        }
        append('"')
    }

    private fun OutputStream.writeUtf8(value: String) = use { write(value.toByteArray(Charsets.UTF_8)) }
}
