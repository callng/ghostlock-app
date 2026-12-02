package com.ghostlock.plugin.core.v2

import java.security.MessageDigest
import java.text.Normalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

object PluginMetadataCodecV2 {
    private const val CONTENT_DOMAIN = "GhostLockPluginContent/2"

    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        allowSpecialFloatingPointValues = false
        explicitNulls = true
    }

    fun decodeManifest(source: String): PluginPackageManifestV2 {
        val manifest = parseManifest(source)
        ManifestSemanticValidator.validate(manifest)
        return manifest
    }

    fun admitManifest(
        source: String,
        operationDescriptorResource: (moduleId: String, resourcePath: String) -> ByteArray?,
    ): AdmittedPluginPackageV2 {
        val manifest = decodeManifest(source)
        return AdmittedPluginPackageV2(
            manifest = manifest,
            operationSurfaces = OperationDescriptorAdmission.validate(
                manifest,
                operationDescriptorResource,
            ),
        )
    }

    fun admitManifestClosure(
        source: String,
        includedModuleIds: Set<String>,
        operationDescriptorResource: (moduleId: String, resourcePath: String) -> ByteArray?,
    ): AdmittedPluginPackageV2 {
        val manifest = decodeManifest(source)
        require(includedModuleIds.isNotEmpty()) { "admitted module closure must not be empty" }
        require(includedModuleIds.all { id -> manifest.modules.any { it.id == id } }) {
            "admitted module closure references an unknown module"
        }
        return AdmittedPluginPackageV2(
            manifest = manifest,
            operationSurfaces = OperationDescriptorAdmission.validate(
                manifest,
                operationDescriptorResource,
                includedModuleIds,
            ),
        )
    }

    fun canonicalManifest(manifest: PluginPackageManifestV2): String =
        JcsCanonicalizer.canonicalize(manifest.source)

    fun semanticContentRoot(manifest: PluginPackageManifestV2): String =
        semanticRoot(canonicalManifest(manifest))

    fun exactPackageObject(manifest: PluginPackageManifestV2): ExactPackageObjectModel =
        ExactPackageObjectModel(manifest.plugin, manifest.target, semanticContentRoot(manifest))

    fun exactModuleObjects(manifest: PluginPackageManifestV2): List<ExactModuleObjectModel> {
        val exactPackage = exactPackageObject(manifest)
        return manifest.modules.map { module ->
            ExactModuleObjectModel(exactPackage, module.id, module.loading)
        }
    }

    fun requireIdentifier(value: String): String = requireId(value)

    internal fun parseJsonObject(source: String, label: String): JsonObject {
        V2JsonScanner(source).scan()
        return try {
            json.parseToJsonElement(source).jsonObject
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("invalid $label JSON", error)
        }
    }

    internal fun canonicalizeJson(source: String): String =
        JcsCanonicalizer.canonicalize(parseJsonObject(source, "plugin v2"))

    internal fun semanticRootOfJson(source: String): String =
        semanticRoot(canonicalizeJson(source))

    private fun parseManifest(source: String): PluginPackageManifestV2 =
        ManifestParser.parse(parseJsonObject(source, "plugin v2 manifest"))

    private fun semanticRoot(canonical: String): String {
        val domain = CONTENT_DOMAIN.encodeToByteArray()
        val bytes = canonical.encodeToByteArray()
        return sha256(ByteArray(domain.size + 1 + bytes.size).also { combined ->
            domain.copyInto(combined)
            combined[domain.size] = 0
            bytes.copyInto(combined, domain.size + 1)
        }).toLowerHex()
    }
}

private object ManifestParser {
    fun parse(root: JsonObject): PluginPackageManifestV2 {
        val reader = root.reader(
            "manifest",
            setOf("format", "plugin", "target", "hostApi", "files", "main", "content"),
        )
        return PluginPackageManifestV2(
            format = contractVersion(reader.obj("format"), "format"),
            plugin = plugin(reader.obj("plugin")),
            target = target(reader.obj("target"), "target"),
            hostApi = hostApi(reader.obj("hostApi")),
            files = reader.array("files").objects("files").map(::file),
            main = module(reader.obj("main"), "main"),
            content = reader.array("content").objects("content").mapIndexed { index, value ->
                module(value, "content[$index]")
            },
            source = root,
        )
    }

    private fun contractVersion(value: JsonObject, label: String): ContractVersionModel {
        val reader = value.reader(label, setOf("major", "minor"))
        return ContractVersionModel(reader.int("major"), reader.int("minor"))
    }

    private fun plugin(value: JsonObject): PluginInfoModel {
        val reader = value.reader(
            "plugin",
            setOf("id", "versionCode", "versionName"),
            setOf("id", "versionCode", "versionName", "name", "vendor"),
        )
        return PluginInfoModel(
            id = reader.id("id"),
            versionCode = reader.long("versionCode", minimum = 1),
            versionName = reader.string("versionName").also { require(it.isNotEmpty()) },
            name = reader.optionalString("name"),
            vendor = reader.optionalString("vendor"),
        )
    }

    private fun target(value: JsonObject, label: String): TargetModel {
        val reader = value.reader(
            label,
            setOf("platform", "architecture"),
            setOf("platform", "architecture", "minimumPlatformVersion"),
        )
        return TargetModel(
            platform = reader.enum("platform"),
            architecture = reader.enum("architecture"),
            minimumPlatformVersion = reader.optionalInt("minimumPlatformVersion"),
        )
    }

    private fun hostApi(value: JsonObject): HostApiRangeModel {
        val reader = value.reader(
            "hostApi",
            setOf("major", "minMinor"),
            setOf("major", "minMinor", "maxMinor"),
        )
        return HostApiRangeModel(
            major = reader.int("major", minimum = 1),
            minMinor = reader.int("minMinor"),
            maxMinor = reader.optionalInt("maxMinor"),
        )
    }

    private fun file(value: JsonObject): FileModel {
        val reader = value.reader("file", setOf("path", "sha256"))
        return FileModel(reader.path("path"), reader.sha256("sha256"))
    }

    private fun module(value: JsonObject, label: String): ModuleModel {
        val required = setOf(
            "id",
            "loading",
            "dependencies",
            "codeRoots",
            "extensionPoints",
            "extensions",
            "services",
            "stateComponents",
            "nativeLibraries",
            "resources",
            "i18n",
        )
        val reader = value.reader(label, required, required + "target")
        return ModuleModel(
            id = reader.id("id"),
            loading = reader.enum("loading"),
            target = reader.optionalObj("target")?.let { target(it, "$label.target") },
            dependencies = reader.array("dependencies").objects("$label.dependencies").map(::dependency),
            codeRoots = reader.array("codeRoots").strings("$label.codeRoots").map(::requirePath),
            extensionPoints = reader.array("extensionPoints").objects("$label.extensionPoints").map(::extensionPoint),
            extensions = reader.array("extensions").objects("$label.extensions").map(::extension),
            services = reader.array("services").objects("$label.services").map(::service),
            stateComponents = reader.array("stateComponents").objects("$label.stateComponents").map(::stateComponent),
            nativeLibraries = reader.array("nativeLibraries").objects("$label.nativeLibraries").map(::nativeLibrary),
            resources = reader.array("resources").objects("$label.resources").map(::resource),
            i18n = reader.array("i18n").objects("$label.i18n").map(::i18n),
        )
    }

    private fun dependency(value: JsonObject): DependencyModel {
        val reader = value.reader(
            "dependency",
            setOf("pluginId", "version"),
            setOf("pluginId", "moduleId", "version"),
        )
        val versionReader = reader.obj("version").reader(
            "dependency.version",
            setOf("minVersionCode"),
            setOf("minVersionCode", "maxVersionCode"),
        )
        return DependencyModel(
            pluginId = reader.id("pluginId"),
            moduleId = reader.optionalString("moduleId")?.let(::requireId),
            version = PluginVersionRangeModel(
                minVersionCode = versionReader.long("minVersionCode", minimum = 1),
                maxVersionCode = versionReader.optionalLong("maxVersionCode", minimum = 1),
            ),
        )
    }

    private fun extensionPoint(value: JsonObject): ExtensionPointModel {
        val reader = value.reader(
            "extensionPoint",
            setOf("id", "cardinality"),
            setOf("id", "interfaceClass", "beanClass", "cardinality"),
        )
        return ExtensionPointModel(
            id = reader.id("id"),
            interfaceClass = reader.optionalString("interfaceClass")?.let(::requireClassName),
            beanClass = reader.optionalString("beanClass")?.let(::requireClassName),
            cardinality = reader.enum("cardinality"),
        )
    }

    private fun extension(value: JsonObject): ExtensionModel {
        val reader = value.reader(
            "extension",
            setOf("point", "id", "properties"),
            setOf("point", "id", "implementationClass", "properties", "order"),
        )
        val point = reader.id("point")
        val properties = reader.obj("properties")
        return ExtensionModel(
            point = point,
            id = reader.id("id"),
            implementationClass = reader.optionalString("implementationClass")?.let(::requireClassName),
            properties = properties,
            order = reader.optionalInt("order", minimum = Int.MIN_VALUE),
            coreProperties = coreProperties(point, properties),
        )
    }

    private fun coreProperties(point: String, value: JsonObject): CoreExtensionPropertiesModel? = when (point) {
        "ghostlock.consumer" -> value.reader(
            point,
            setOf("rootOperation", "operationSurfaceIds", "inputAssemblerClass", "optionsFactoryClass"),
            setOf("rootOperation", "operationSurfaceIds", "inputAssemblerClass", "optionsFactoryClass", "modalContentFactoryClass"),
        ).let { reader ->
            ConsumerExtensionBeanModel(
                rootOperation = operationRef(reader.obj("rootOperation")),
                operationSurfaceIds = reader.array("operationSurfaceIds").objects("$point.operationSurfaceIds").map(::operationSurfaceId),
                inputAssemblerClass = requireClassName(reader.string("inputAssemblerClass")),
                optionsFactoryClass = requireClassName(reader.string("optionsFactoryClass")),
                modalContentFactoryClass = reader.optionalString("modalContentFactoryClass")?.let(::requireClassName),
            )
        }
        "ghostlock.configurationSource" -> value.reader(
            point,
            setOf("outputKind", "domains"),
            setOf("outputKind", "configurationTypeId", "artifactKind", "domains"),
        ).let { reader ->
            val outputKind = reader.string("outputKind")
            require(outputKind in setOf("CONFIGURATION", "ARTIFACT")) {
                "configuration source outputKind is unsupported"
            }
            val configurationType = reader.optionalObj("configurationTypeId")?.let(::configurationTypeId)
            val artifactKind = reader.optionalString("artifactKind")?.let(::requireId)
            require((outputKind == "CONFIGURATION") == (configurationType != null)) { "configuration source output kind/type mismatch" }
            require((outputKind == "ARTIFACT") == (artifactKind != null)) { "configuration source output kind/artifact mismatch" }
            val domains = reader.array("domains").strings("$point.domains").map {
                enumValue<OperationDomainModel>(it, "configuration source domain")
            }
            require(domains.isNotEmpty() && domains.size == domains.toSet().size) {
                "configuration source domains must be non-empty and unique"
            }
            ConfigurationSourceBeanModel(
                outputKind = outputKind,
                configurationTypeId = configurationType,
                artifactKind = artifactKind,
                domains = domains.toSet(),
            )
        }
        "ghostlock.configurationRepository" -> value.reader(
            point,
            setOf("documentClass"),
            setOf("documentClass", "editorFactoryClass"),
        ).let { reader ->
            ConfigurationRepositoryBeanModel(
                documentClass = requireClassName(reader.string("documentClass")),
                editorFactoryClass = reader.optionalString("editorFactoryClass")?.let(::requireClassName),
            )
        }
        "ghostlock.extractionCatalog" -> {
            value.reader(point, emptySet())
            ExtractionCatalogBeanModel
        }
        "ghostlock.configurationResource" -> value.reader(
            point,
            setOf("configurationTypeId", "resourceId", "displayNameKey"),
        ).let { reader ->
            ConfigurationResourceBeanModel(
                configurationTypeId = configurationTypeId(reader.obj("configurationTypeId")),
                resourceId = reader.id("resourceId"),
                displayNameKey = reader.id("displayNameKey"),
            )
        }
        "ghostlock.artifactResource" -> value.reader(
            point,
            setOf("kind", "resourceId", "mediaType", "displayNameKey"),
        ).let { reader ->
            ArtifactResourceBeanModel(
                kind = reader.id("kind"),
                resourceId = reader.id("resourceId"),
                mediaType = reader.string("mediaType"),
                displayNameKey = reader.id("displayNameKey"),
            )
        }
        "ghostlock.operationSurface" -> value.reader(
            point,
            setOf("surfaceId", "serviceInterface", "dispatcherClass", "requestEncoderClass", "descriptorResource"),
        ).let { reader ->
            OperationSurfaceBeanModel(
                surfaceId = operationSurfaceId(reader.obj("surfaceId")),
                serviceInterface = requireClassName(reader.string("serviceInterface")),
                dispatcherClass = requireClassName(reader.string("dispatcherClass")),
                requestEncoderClass = requireClassName(reader.string("requestEncoderClass")),
                descriptorResource = reader.path("descriptorResource"),
            )
        }
        else -> null
    }

    private fun operationSurfaceId(value: JsonObject): OperationSurfaceIdModel {
        val reader = value.reader("operationSurfaceId", setOf("pluginId", "localId"))
        return OperationSurfaceIdModel(reader.id("pluginId"), reader.id("localId"))
    }

    private fun operationRef(value: JsonObject): OperationRefModel {
        val reader = value.reader("operationRef", setOf("surfaceId", "operationId"))
        val operationId = reader.id("operationId")
        return OperationRefModel(operationSurfaceId(reader.obj("surfaceId")), operationId)
    }

    private fun configurationTypeId(value: JsonObject): ConfigurationTypeIdModel {
        val reader = value.reader("configurationTypeId", setOf("ownerPluginId", "localId"))
        return ConfigurationTypeIdModel(reader.id("ownerPluginId"), reader.id("localId"))
    }

    private fun service(value: JsonObject): ServiceModel {
        val reader = value.reader("service", setOf("interfaceClass", "implementationClass", "scope"))
        return ServiceModel(
            interfaceClass = requireClassName(reader.string("interfaceClass")),
            implementationClass = requireClassName(reader.string("implementationClass")),
            scope = reader.enum("scope"),
        )
    }

    private fun stateComponent(value: JsonObject): StateComponentModel {
        val reader = value.reader(
            "stateComponent",
            setOf("id", "implementationClass", "stateClass", "storage"),
        )
        return StateComponentModel(
            id = reader.id("id"),
            implementationClass = requireClassName(reader.string("implementationClass")),
            stateClass = requireClassName(reader.string("stateClass")),
            storage = reader.id("storage"),
        )
    }

    private fun nativeLibrary(value: JsonObject): NativeLibraryModel {
        val reader = value.reader(
            "nativeLibrary",
            setOf("logicalName", "path", "platform", "architecture"),
            setOf("logicalName", "path", "platform", "architecture", "elfClass", "elfMachine"),
        )
        val elfClass = reader.optionalInt("elfClass")
        require(elfClass == null || elfClass == 32 || elfClass == 64) {
            "nativeLibrary.elfClass must be 32 or 64"
        }
        return NativeLibraryModel(
            logicalName = reader.id("logicalName"),
            path = reader.path("path"),
            platform = reader.enum("platform"),
            architecture = reader.enum("architecture"),
            elfClass = elfClass,
            elfMachine = reader.optionalInt("elfMachine", maximum = 65535),
        )
    }

    private fun resource(value: JsonObject): ResourceModel {
        val reader = value.reader(
            "resource",
            setOf("id", "path"),
            setOf("id", "path", "mediaType"),
        )
        return ResourceModel(reader.id("id"), reader.path("path"), reader.optionalString("mediaType"))
    }

    private fun i18n(value: JsonObject): I18nBundleModel {
        val reader = value.reader("i18n", setOf("namespace", "path"))
        return I18nBundleModel(reader.id("namespace"), reader.path("path"))
    }
}

internal class ObjectReader(
    private val value: JsonObject,
    private val label: String,
    required: Set<String>,
    optional: Set<String>,
) {
    init {
        val allowed = required + optional
        require(value.keys.containsAll(required)) { "$label is missing ${required - value.keys}" }
        require(value.keys.all(allowed::contains)) { "$label has unknown members ${value.keys - allowed}" }
        require(value.values.none { it is JsonNull }) { "$label does not permit null" }
    }

    fun obj(name: String): JsonObject = element(name).asObject("$label.$name")
    fun optionalObj(name: String): JsonObject? = value[name]?.asObject("$label.$name")
    fun array(name: String): JsonArray = element(name) as? JsonArray ?: fail("$label.$name must be an array")
    fun string(name: String): String = element(name).asString("$label.$name")
    fun optionalString(name: String): String? = value[name]?.asString("$label.$name")
    fun id(name: String): String = requireId(string(name))
    fun path(name: String): String = requirePath(string(name))
    fun sha256(name: String): String = string(name).also {
        require(SHA256.matches(it)) { "$label.$name is not lowercase SHA-256" }
    }
    fun boolean(name: String): Boolean =
        (element(name) as? JsonPrimitive)?.booleanOrNull ?: fail("$label.$name must be boolean")
    fun long(name: String, minimum: Long = 0, maximum: Long = SAFE_INTEGER): Long =
        element(name).asLong("$label.$name").also {
            require(it in minimum..maximum) { "$label.$name is out of range" }
        }
    fun optionalLong(name: String, minimum: Long = 0, maximum: Long = SAFE_INTEGER): Long? =
        value[name]?.asLong("$label.$name")?.also {
            require(it in minimum..maximum) { "$label.$name is out of range" }
        }
    fun int(name: String, minimum: Int = 0, maximum: Int = Int.MAX_VALUE): Int =
        long(name, minimum.toLong(), maximum.toLong()).toInt()
    fun optionalInt(name: String, minimum: Int = 0, maximum: Int = Int.MAX_VALUE): Int? =
        optionalLong(name, minimum.toLong(), maximum.toLong())?.toInt()
    inline fun <reified T : Enum<T>> enum(name: String): T = enumValue(string(name), "$label.$name")

    private fun element(name: String): JsonElement = value[name] ?: fail("$label.$name is required")
}

internal fun JsonObject.reader(
    label: String,
    required: Set<String>,
    optional: Set<String> = required,
): ObjectReader = ObjectReader(this, label, required, optional)

internal fun JsonElement.asObject(label: String): JsonObject = this as? JsonObject
    ?: fail("$label must be an object")
internal fun JsonElement.asString(label: String): String =
    (this as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
        ?: fail("$label must be a string")
internal fun JsonElement.asLong(label: String): Long =
    (this as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull
        ?: fail("$label must be an integer")
internal fun JsonArray.objects(label: String): List<JsonObject> =
    mapIndexed { index, item -> item.asObject("$label[$index]") }
internal fun JsonArray.strings(label: String): List<String> =
    mapIndexed { index, item -> item.asString("$label[$index]") }
internal fun fail(message: String): Nothing = throw IllegalArgumentException(message)

private const val SAFE_INTEGER = 9_007_199_254_740_991L
private val ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
private val SHA256 = Regex("[0-9a-f]{64}")
private val CLASS_NAME = Regex("(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)+[A-Za-z_$][A-Za-z0-9_$]*")

internal fun requireId(value: String): String = value.also {
    require(ID.matches(it)) { "invalid identifier: $it" }
}

internal fun requirePath(value: String): String = value.also {
    require(it.isNotEmpty() && !it.startsWith('/') && '\\' !in it) { "invalid package path: $it" }
    require(it.split('/').none { segment -> segment.isEmpty() || segment == "." || segment == ".." }) {
        "package path contains an unsafe segment: $it"
    }
}

internal fun requireClassName(value: String): String = value.also {
    require(CLASS_NAME.matches(it)) { "invalid Java binary class name: $it" }
}

internal inline fun <reified T : Enum<T>> enumValue(value: String, label: String): T =
    enumValues<T>().firstOrNull { it.name == value } ?: fail("$label has unsupported value $value")

private class V2JsonScanner(private val source: String) {
    private var index = 0

    fun scan() {
        skipWhitespace()
        parseValue()
        skipWhitespace()
        require(index == source.length) { "trailing JSON content at offset $index" }
    }

    private fun parseValue() {
        require(index < source.length) { "missing JSON value" }
        when (source[index]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            '-', in '0'..'9' -> parseInteger()
            else -> fail("invalid JSON value at offset $index")
        }
    }

    private fun parseObject() {
        index++
        skipWhitespace()
        if (consume('}')) return
        val names = mutableSetOf<String>()
        while (true) {
            require(index < source.length && source[index] == '"') {
                "object key must be a string at offset $index"
            }
            val name = parseString()
            require(names.add(name)) { "duplicate JSON member: $name" }
            skipWhitespace()
            require(consume(':')) { "missing ':' at offset $index" }
            skipWhitespace()
            parseValue()
            skipWhitespace()
            if (consume('}')) return
            require(consume(',')) { "missing ',' at offset $index" }
            skipWhitespace()
        }
    }

    private fun parseArray() {
        index++
        skipWhitespace()
        if (consume(']')) return
        while (true) {
            parseValue()
            skipWhitespace()
            if (consume(']')) return
            require(consume(',')) { "missing ',' at offset $index" }
            skipWhitespace()
        }
    }

    private fun parseString(): String {
        require(consume('"'))
        val output = StringBuilder()
        while (index < source.length) {
            when (val character = source[index++]) {
                '"' -> return output.toString().also(::requireNfcAndScalar)
                '\\' -> output.append(parseEscape())
                else -> {
                    require(character.code >= 0x20) { "control character in JSON string" }
                    output.append(character)
                }
            }
        }
        fail("unterminated JSON string")
    }

    private fun parseEscape(): Char = when (
        val character = source.getOrNull(index++) ?: fail("unterminated JSON escape")
    ) {
        '"', '\\', '/' -> character
        'b' -> '\b'
        'f' -> '\u000c'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> {
            require(index + 4 <= source.length) { "short unicode escape" }
            source.substring(index, index + 4).toIntOrNull(16)?.toChar().also { index += 4 }
                ?: fail("invalid unicode escape")
        }
        else -> fail("invalid JSON escape: \\$character")
    }

    private fun parseInteger() {
        val start = index
        consume('-')
        require(index < source.length)
        if (consume('0')) {
            require(index == source.length || source[index] !in '0'..'9') {
                "leading zero in JSON number"
            }
        } else {
            require(source[index] in '1'..'9') { "invalid integer at offset $index" }
            while (index < source.length && source[index] in '0'..'9') index++
        }
        require(
            index == source.length ||
                source[index] != '.' && source[index] != 'e' && source[index] != 'E',
        ) { "manifest numbers must be integers" }
        val value = source.substring(start, index).toLongOrNull()
            ?: fail("integer outside signed 64-bit range")
        require(value in -SAFE_INTEGER..SAFE_INTEGER) { "integer outside I-JSON safe range" }
    }

    private fun literal(value: String) {
        require(source.regionMatches(index, value, 0, value.length)) {
            "invalid literal at offset $index"
        }
        index += value.length
    }

    private fun skipWhitespace() {
        while (index < source.length && source[index] in setOf(' ', '\t', '\n', '\r')) index++
    }

    private fun consume(expected: Char): Boolean =
        index < source.length && source[index] == expected && run {
            index++
            true
        }
}

private fun requireNfcAndScalar(value: String) {
    require(Normalizer.isNormalized(value, Normalizer.Form.NFC)) {
        "all JSON strings must already be NFC"
    }
    var index = 0
    while (index < value.length) {
        val character = value[index]
        when {
            Character.isHighSurrogate(character) -> {
                require(index + 1 < value.length && Character.isLowSurrogate(value[index + 1])) {
                    "unpaired high surrogate"
                }
                index += 2
            }
            Character.isLowSurrogate(character) -> fail("unpaired low surrogate")
            else -> index++
        }
    }
}

private object JcsCanonicalizer {
    fun canonicalize(value: JsonElement): String = buildString { appendValue(value) }

    private fun StringBuilder.appendValue(value: JsonElement) {
        when (value) {
            JsonNull -> append("null")
            is JsonObject -> {
                append('{')
                value.entries.sortedBy(Map.Entry<String, JsonElement>::key)
                    .forEachIndexed { index, (key, child) ->
                        if (index > 0) append(',')
                        appendString(key)
                        append(':')
                        appendValue(child)
                    }
                append('}')
            }
            is JsonArray -> {
                append('[')
                value.forEachIndexed { index, child ->
                    if (index > 0) append(',')
                    appendValue(child)
                }
                append(']')
            }
            is JsonPrimitive -> when {
                value.isString -> appendString(value.content)
                value.booleanOrNull != null -> append(value.content)
                else -> append(value.longOrNull ?: fail("JCS manifest number must be an integer"))
            }
        }
    }

    private fun StringBuilder.appendString(value: String) {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\u000c' -> append("\\f")
                '\r' -> append("\\r")
                else -> if (character.code < 0x20) {
                    append("\\u%04x".format(character.code))
                } else {
                    append(character)
                }
            }
        }
        append('"')
    }
}

private fun sha256(input: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(input)

private fun ByteArray.toLowerHex(): String =
    joinToString("") { "%02x".format(it.toInt() and 0xff) }
