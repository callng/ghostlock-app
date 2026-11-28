package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ExtensionArea
import com.ghostlock.plugin.api.v2.ExtensionPointName
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginFailurePhase
import com.ghostlock.plugin.core.v2.ExtensionModel
import com.ghostlock.plugin.core.v2.BackendExtensionBeanModel
import com.ghostlock.plugin.core.v2.ConfigurationExchangeBeanModel
import com.ghostlock.plugin.core.v2.ConfigurationResourceBeanModel
import com.ghostlock.plugin.core.v2.ConfigurationTypeBeanModel
import com.ghostlock.plugin.core.v2.CoreExtensionPropertiesModel
import com.ghostlock.plugin.core.v2.CustomExecutorBeanModel
import com.ghostlock.plugin.core.v2.ExtractorBeanModel
import com.ghostlock.plugin.core.v2.ExtensionPointCardinalityModel
import com.ghostlock.plugin.core.v2.ExtensionPointModel
import com.ghostlock.plugin.core.v2.ModuleLoadingModel
import com.ghostlock.plugin.core.v2.OperationSurfaceBeanModel
import com.ghostlock.plugin.core.v2.PreparationToolBeanModel
import com.ghostlock.plugin.core.v2.ArtifactResourceBeanModel
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import java.util.Collections
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.reflect.full.createType

class PluginExtensionRuntime internal constructor(
    pluginSet: PluginSet,
    private val modules: PluginModuleRuntime,
    private val contexts: PluginRuntimeContextFactory,
) : AutoCloseable {
    private val json = Json { ignoreUnknownKeys = false }
    private val points: Map<String, RuntimePoint>
    private val contributions: Map<String, List<RuntimeContribution>>
    private val core: MutableMap<String, MutableList<CoreRuntimeContribution>>
    private val constructed = ArrayList<Any>()
    private val failures = ArrayList<PluginFailure>()
    private var closed = false

    init {
        val pointMap = linkedMapOf<String, RuntimePoint>()
        pluginSet.moduleOrder.forEach { loaded ->
            val ownerId = loaded.runtimeId()
            loaded.module.extensionPoints.forEach { model ->
                require(pointMap.put(model.id, admitPoint(ownerId, model)) == null) {
                    "duplicate loaded extension point ${model.id}"
                }
            }
        }
        points = Collections.unmodifiableMap(pointMap)

        val custom = linkedMapOf<String, MutableList<RuntimeContribution>>()
        val coreMap = linkedMapOf<String, MutableList<CoreRuntimeContribution>>()
        pluginSet.moduleOrder.forEachIndexed { moduleIndex, loaded ->
            val contributorId = loaded.runtimeId()
            loaded.module.extensions.forEachIndexed { declarationIndex, model ->
                if (model.point in CORE_EXTENSION_POINTS) {
                    try {
                        coreMap.getOrPut(model.point, ::arrayListOf) += admitCoreContribution(
                            loaded,
                            model,
                            moduleIndex,
                            declarationIndex,
                        )
                    } catch (error: Throwable) {
                        val failure = contexts.failure(
                            contributorId,
                            "${model.point}/${model.id}",
                            PluginFailurePhase.VALIDATE,
                            error,
                        )
                        if (loaded.module.loading == ModuleLoadingModel.OPTIONAL) failures += failure else throw failure
                    }
                } else {
                    val point = requireNotNull(points[model.point]) {
                        "loaded extension ${model.id} references unavailable point ${model.point}"
                    }
                    try {
                        val admitted = admitContribution(
                            point,
                            contributorId,
                            loaded.module.loading,
                            model,
                            moduleIndex,
                            declarationIndex,
                        )
                        custom.getOrPut(model.point, ::arrayListOf) += admitted
                    } catch (error: Throwable) {
                        val failure = contexts.failure(
                            contributorId,
                            "${model.point}/${model.id}",
                            PluginFailurePhase.VALIDATE,
                            error,
                        )
                        if (loaded.module.loading == ModuleLoadingModel.OPTIONAL) failures += failure else throw failure
                    }
                }
            }
        }
        contributions = Collections.unmodifiableMap(
            custom.mapValues { (_, values) ->
                Collections.unmodifiableList(values.sortedWith(CONTRIBUTION_ORDER))
            },
        )
        core = coreMap.mapValuesTo(linkedMapOf()) { (_, values) ->
            values.sortedWith(CORE_CONTRIBUTION_ORDER).toMutableList()
        }
        points.values.forEach { point -> validateCardinality(point, contributions[point.model.id].orEmpty().size) }
    }

    fun view(moduleId: RuntimeModuleId): ExtensionArea = ExtensionView(moduleId)

    fun failures(): List<PluginFailure> = Collections.unmodifiableList(failures.toList())

    internal fun coreContributions(point: String): List<CoreRuntimeContribution> =
        Collections.unmodifiableList(core[point].orEmpty().toList())

    internal fun coreExtensionRefs(point: String): List<ExactExtensionRef> =
        Collections.unmodifiableList(core[point].orEmpty().map(CoreRuntimeContribution::exactRef))

    internal fun requireCoreContribution(ref: ExactExtensionRef): CoreRuntimeContribution {
        val matches = core[ref.extensionPointId].orEmpty().filter { contribution ->
            contribution.model.id == ref.extensionId &&
                contribution.owner.module.id == ref.moduleId &&
                contribution.owner.plugin.toApiIdentity() == ref.plugin
        }
        check(matches.size == 1) {
            "exact extension reference does not identify one admitted core contribution"
        }
        return matches.single()
    }

    internal fun removeCoreContribution(contribution: CoreRuntimeContribution) {
        core[contribution.model.point]?.remove(contribution)
    }

    internal fun registeredCorePoints(): Set<String> = CORE_EXTENSION_POINTS.keys

    private fun admitCoreContribution(
        owner: LoadedPluginModule,
        model: ExtensionModel,
        moduleIndex: Int,
        declarationIndex: Int,
    ): CoreRuntimeContribution {
        val schema = requireNotNull(CORE_EXTENSION_POINTS[model.point]) { "unknown core point ${model.point}" }
        val properties = requireNotNull(model.coreProperties) { "core contribution has no decoded properties" }
        require(schema.propertiesType.isInstance(properties)) {
            "core contribution properties do not match ${schema.propertiesType.name}"
        }
        val moduleId = owner.runtimeId()
        coreOwnedClassNames(model, properties).forEach { className ->
            modules.requireOwnedClass(moduleId, className)
        }
        return CoreRuntimeContribution(
            owner = owner,
            model = model,
            properties = properties,
            order = model.order ?: 0,
            moduleIndex = moduleIndex,
            declarationIndex = declarationIndex,
        )
    }

    @Synchronized
    private fun <T : Any> resolve(requester: RuntimeModuleId, requested: ExtensionPointName<T>): List<T> {
        check(!closed) { "extension runtime is closed" }
        val point = requireNotNull(points[requested.name]) { "extension point is not loaded: ${requested.name}" }
        require(point.type === requested.type) { "extension point class identity mismatch for ${requested.name}" }
        val requesterLoader = modules.loader(requester.pluginId, requester.moduleId)
        require(requesterLoader.loadClass(point.type.name) === point.type) {
            "extension point ${requested.name} is not visible to $requester"
        }
        val values = contributions[requested.name].orEmpty().mapNotNull { contribution ->
            contribution.failure?.let { failure ->
                if (contribution.loading == ModuleLoadingModel.OPTIONAL) return@mapNotNull null
                throw failure
            }
            try {
                contribution.instance ?: construct(contribution).also {
                    contribution.instance = it
                    constructed += it
                }
            } catch (error: Throwable) {
                val failure = contexts.failure(
                    contribution.moduleId,
                    "${contribution.model.point}/${contribution.model.id}",
                    PluginFailurePhase.CONSTRUCT,
                    error.unwrapInvocation(),
                )
                contribution.failure = failure
                if (contribution.loading == ModuleLoadingModel.OPTIONAL) {
                    failures += failure
                    null
                } else {
                    throw failure
                }
            }
        }
        validateCardinality(point, values.size)
        return Collections.unmodifiableList(values.map { requireNotNull(requested.type.cast(it)) })
    }

    private fun construct(contribution: RuntimeContribution): Any = when (val factory = contribution.factory) {
        is ExtensionFactory.Interface -> factory.constructor.newInstance(contexts.context(contribution.moduleId, null))
        is ExtensionFactory.Bean -> json.decodeFromJsonElement(factory.serializer, contribution.model.properties)
    }

    private fun admitPoint(owner: RuntimeModuleId, model: ExtensionPointModel): RuntimePoint {
        val className = model.interfaceClass ?: requireNotNull(model.beanClass)
        return RuntimePoint(owner, model, modules.requireOwnedClass(owner, className))
    }

    @Suppress("UNCHECKED_CAST")
    private fun admitContribution(
        point: RuntimePoint,
        contributor: RuntimeModuleId,
        loading: ModuleLoadingModel,
        model: ExtensionModel,
        moduleIndex: Int,
        declarationIndex: Int,
    ): RuntimeContribution {
        val contributorLoader = modules.loader(contributor.pluginId, contributor.moduleId)
        require(contributorLoader.loadClass(point.type.name) === point.type) {
            "contribution does not see the extension point owner class"
        }
        val factory = if (point.model.interfaceClass != null) {
            val implementationName = requireNotNull(model.implementationClass) {
                "interface extension must declare implementationClass"
            }
            val implementation = modules.requireOwnedClass(contributor, implementationName)
            require(point.type.isAssignableFrom(implementation)) {
                "extension implementation does not implement the exact point interface"
            }
            val constructors = implementation.constructors.filter { constructor ->
                Modifier.isPublic(constructor.modifiers) &&
                    constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
            }
            require(constructors.size == 1 && implementation.constructors.size == 1) {
                "extension implementation must have exactly one public (PluginContext) constructor"
            }
            ExtensionFactory.Interface(constructors.single())
        } else {
            require(model.implementationClass == null) { "bean extension cannot declare implementationClass" }
            val serializer = serializer(point.type.kotlin.createType()) as KSerializer<Any>
            json.decodeFromJsonElement(serializer, model.properties)
            ExtensionFactory.Bean(serializer)
        }
        return RuntimeContribution(
            contributor,
            loading,
            model,
            factory,
            model.order ?: 0,
            moduleIndex,
            declarationIndex,
        )
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val closeFailures = ArrayList<Throwable>()
        constructed.asReversed().forEach { value ->
            if (value is AutoCloseable) {
                try {
                    value.close()
                } catch (error: Throwable) {
                    closeFailures += error
                }
            }
        }
        constructed.clear()
        if (closeFailures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more extensions failed to close", closeFailures)
        }
    }

    private inner class ExtensionView(private val requester: RuntimeModuleId) : ExtensionArea {
        override fun <T : Any> extensions(point: ExtensionPointName<T>): List<T> = resolve(requester, point)
    }
}

internal data class CoreRuntimeContribution(
    val owner: LoadedPluginModule,
    val model: ExtensionModel,
    val properties: CoreExtensionPropertiesModel,
    val order: Int,
    val moduleIndex: Int,
    val declarationIndex: Int,
)

internal fun CoreRuntimeContribution.exactRef(): ExactExtensionRef = ExactExtensionRef(
    plugin = owner.plugin.toApiIdentity(),
    moduleId = owner.module.id,
    extensionPointId = model.point,
    extensionId = model.id,
)

private data class RuntimePoint(
    val owner: RuntimeModuleId,
    val model: ExtensionPointModel,
    val type: Class<*>,
)

private data class RuntimeContribution(
    val moduleId: RuntimeModuleId,
    val loading: ModuleLoadingModel,
    val model: ExtensionModel,
    val factory: ExtensionFactory,
    val order: Int,
    val moduleIndex: Int,
    val declarationIndex: Int,
) {
    var instance: Any? = null
    var failure: PluginFailure? = null
}

private sealed interface ExtensionFactory {
    data class Interface(val constructor: Constructor<*>) : ExtensionFactory
    data class Bean(val serializer: KSerializer<Any>) : ExtensionFactory
}

private fun validateCardinality(point: RuntimePoint, size: Int) {
    when (point.model.cardinality) {
        ExtensionPointCardinalityModel.ONE -> require(size == 1) {
            "extension point ${point.model.id} requires exactly one contribution"
        }
        ExtensionPointCardinalityModel.ZERO_OR_ONE -> require(size <= 1) {
            "extension point ${point.model.id} accepts at most one contribution"
        }
        ExtensionPointCardinalityModel.MANY -> Unit
    }
}

private fun LoadedPluginModule.runtimeId(): RuntimeModuleId =
    RuntimeModuleId(plugin.identity.pluginId, module.id)

private fun Throwable.unwrapInvocation(): Throwable =
    (this as? java.lang.reflect.InvocationTargetException)?.targetException ?: this

private val CONTRIBUTION_ORDER = compareBy<RuntimeContribution>(
    RuntimeContribution::order,
    RuntimeContribution::moduleIndex,
    RuntimeContribution::declarationIndex,
)

private data class CorePointSchema(val propertiesType: Class<out CoreExtensionPropertiesModel>)

private val CORE_EXTENSION_POINTS = mapOf(
    "ghostlock.backend" to CorePointSchema(BackendExtensionBeanModel::class.java),
    "ghostlock.preparationTool" to CorePointSchema(PreparationToolBeanModel::class.java),
    "ghostlock.extractor" to CorePointSchema(ExtractorBeanModel::class.java),
    "ghostlock.customExecutor" to CorePointSchema(CustomExecutorBeanModel::class.java),
    "ghostlock.configurationType" to CorePointSchema(ConfigurationTypeBeanModel::class.java),
    "ghostlock.configurationImporter" to CorePointSchema(ConfigurationExchangeBeanModel::class.java),
    "ghostlock.configurationExporter" to CorePointSchema(ConfigurationExchangeBeanModel::class.java),
    "ghostlock.configurationResource" to CorePointSchema(ConfigurationResourceBeanModel::class.java),
    "ghostlock.artifactResource" to CorePointSchema(ArtifactResourceBeanModel::class.java),
    "ghostlock.operationSurface" to CorePointSchema(OperationSurfaceBeanModel::class.java),
)

private fun coreOwnedClassNames(
    model: ExtensionModel,
    properties: CoreExtensionPropertiesModel,
): List<String> = when (properties) {
    is BackendExtensionBeanModel -> emptyList()
    is PreparationToolBeanModel -> listOfNotNull(properties.entryClass, properties.requestClass, properties.reportClass)
    is ExtractorBeanModel -> listOf(properties.catalogClass)
    ConfigurationTypeBeanModel, is ConfigurationExchangeBeanModel -> listOf(requireNotNull(model.implementationClass))
    is ConfigurationResourceBeanModel, is ArtifactResourceBeanModel -> emptyList()
    is CustomExecutorBeanModel -> listOf(properties.runtimeEntryClass)
    is OperationSurfaceBeanModel -> listOf(properties.dispatcherClass, properties.requestEncoderClass)
}

private val CORE_CONTRIBUTION_ORDER = compareBy<CoreRuntimeContribution>(
    CoreRuntimeContribution::order,
    CoreRuntimeContribution::moduleIndex,
    CoreRuntimeContribution::declarationIndex,
)
