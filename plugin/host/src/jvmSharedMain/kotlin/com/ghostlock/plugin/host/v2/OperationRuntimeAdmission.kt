package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.BuiltinOperationType
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationDocument
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.FrozenRefStatus
import com.ghostlock.plugin.api.v2.OperationDescriptor
import com.ghostlock.plugin.api.v2.OperationDispatcher
import com.ghostlock.plugin.api.v2.OperationId
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.RequestSlotDescriptor
import com.ghostlock.plugin.api.v2.OperationRequestEncoder
import com.ghostlock.plugin.api.v2.OperationClient
import com.ghostlock.plugin.api.v2.OperationSurfaceDescriptor
import com.ghostlock.plugin.api.v2.OperationSurfaceId
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.PluginTypeId
import com.ghostlock.plugin.api.v2.RunArtifact
import com.ghostlock.plugin.api.v2.RunResources
import com.ghostlock.plugin.api.v2.ServiceScope
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginFailurePhase
import com.ghostlock.plugin.core.v2.ModuleLoadingModel
import com.ghostlock.plugin.core.v2.OperationDomainModel
import com.ghostlock.plugin.core.v2.OperationSurfaceBeanModel
import com.ghostlock.plugin.core.v2.OperationSurfaceDeclarationModel
import com.ghostlock.plugin.core.v2.OperationTypeModel
import java.lang.reflect.Modifier
import java.util.Collections
import kotlinx.serialization.serializer
import kotlin.reflect.full.createType

class OperationRuntimeAdmission internal constructor(
    private val modules: PluginModuleRuntime,
    services: PluginServiceRuntime,
    extensions: PluginExtensionRuntime,
    private val contexts: PluginRuntimeContextFactory,
) {
    val surfaces: List<OperationSurfaceDescriptor>
    private val admittedById: Map<OperationSurfaceId, AdmittedOperationSurfaceRuntime>
    private val admissionFailures = ArrayList<PluginFailure>()

    init {
        val admitted = ArrayList<AdmittedOperationSurfaceRuntime>()
        extensions.coreContributions("ghostlock.operationSurface").forEach { contribution ->
            val moduleId = RuntimeModuleId(
                contribution.owner.plugin.identity.pluginId,
                contribution.owner.module.id,
            )
            try {
                val bean = contribution.properties as OperationSurfaceBeanModel
                val declaration = contribution.owner.plugin.admitted.operationSurfaces.singleOrNull {
                    it.id == bean.surfaceId
                } ?: error("operation surface has no admitted descriptor")
                val loader = modules.loader(moduleId.pluginId, moduleId.moduleId)
                val serviceInterface = loader.loadClass(bean.serviceInterface)
                require(services.hasExactService(moduleId, serviceInterface, ServiceScope.RUN_SESSION)) {
                    "operation surface service is not the exact admitted RUN_SESSION service"
                }
                val dispatcherClass = modules.requireOwnedClass(moduleId, bean.dispatcherClass)
                require(OperationDispatcher::class.java.isAssignableFrom(dispatcherClass)) {
                    "generated dispatcher does not implement OperationDispatcher"
                }
                val constructors = dispatcherClass.constructors.filter { Modifier.isPublic(it.modifiers) }
                require(constructors.size == 1) { "generated dispatcher must have one public constructor" }
                val constructor = constructors.single()
                require(
                    constructor.parameterTypes.contentEquals(
                        arrayOf(RunResources::class.java, Function0::class.java),
                    ),
                ) { "generated dispatcher constructor differs from the admitted runtime contract" }
                validateOperationTypes(declaration)
                val expected = declaration.toApiDescriptor()
                val probe = constructor.newInstance(AdmissionRunResources, { error("admission must not resolve service") })
                    as OperationDispatcher
                require(probe.descriptor == expected) {
                    "generated dispatcher descriptor differs from the admitted descriptor"
                }
                val encoderClass = modules.requireOwnedClass(moduleId, bean.requestEncoderClass)
                require(OperationRequestEncoder::class.java.isAssignableFrom(encoderClass)) {
                    "generated request encoder does not implement OperationRequestEncoder"
                }
                val encoderConstructors = encoderClass.constructors.filter { Modifier.isPublic(it.modifiers) }
                require(encoderConstructors.size == 1 && encoderConstructors.single().parameterCount == 0) {
                    "generated request encoder must have one public no-argument constructor"
                }
                val encoder = encoderConstructors.single().newInstance() as OperationRequestEncoder
                require(encoder.descriptor == expected) {
                    "generated request encoder descriptor differs from the admitted descriptor"
                }
                admitted += AdmittedOperationSurfaceRuntime(
                    owner = moduleId,
                    descriptor = expected,
                    serviceInterface = serviceInterface,
                    dispatcherConstructor = constructor,
                    requestEncoderConstructor = encoderConstructors.single(),
                )
            } catch (error: Throwable) {
                val failure = contexts.failure(
                    moduleId,
                    "${contribution.model.point}/${contribution.model.id}",
                    PluginFailurePhase.VALIDATE,
                    error,
                )
                if (contribution.owner.module.loading == ModuleLoadingModel.OPTIONAL) {
                    admissionFailures += failure
                    extensions.removeCoreContribution(contribution)
                } else {
                    throw failure
                }
            }
        }
        require(admitted.map { it.descriptor.id }.toSet().size == admitted.size) {
            "runtime operation surface ids must be unique"
        }
        admittedById = Collections.unmodifiableMap(admitted.associateBy { it.descriptor.id })
        surfaces = Collections.unmodifiableList(admitted.map { it.descriptor })
    }

    fun failures(): List<PluginFailure> = Collections.unmodifiableList(admissionFailures.toList())

    internal fun runtime(id: OperationSurfaceId): AdmittedOperationSurfaceRuntime =
        requireNotNull(admittedById[id]) { "operation surface is not admitted: $id" }

    internal fun runtimeOrNull(id: OperationSurfaceId): AdmittedOperationSurfaceRuntime? = admittedById[id]

    internal fun generatedClient(ref: OperationRef): OperationClient<*, *>? {
        val runtime = runtimeOrNull(ref.surfaceId) ?: return null
        if (runtime.descriptor.operations.none { it.ref == ref }) return null
        val encoder = runtime.requestEncoderConstructor.newInstance() as OperationRequestEncoder
        return encoder.client(ref)?.also { client ->
            require(client.ref == ref) { "generated OperationClient changed its operation identity" }
        }
    }

    private fun validateOperationTypes(surface: OperationSurfaceDeclarationModel) {
        surface.operations.forEach { operation ->
            sequenceOf(operation.requestType, operation.successValueType).forEach(::validateType)
        }
    }

    private fun validateType(type: OperationTypeModel) {
        when (type) {
            is OperationTypeModel.Builtin, is OperationTypeModel.ArtifactRefType -> Unit
            is OperationTypeModel.ListType -> validateType(type.element)
            is OperationTypeModel.StringMapType -> validateType(type.value)
            is OperationTypeModel.PluginDto -> validatePluginType(type.id)
            is OperationTypeModel.ConfigurationRefType -> validatePluginType(type.valueType)
        }
    }

    private fun validatePluginType(type: com.ghostlock.plugin.core.v2.PluginTypeIdModel) {
        val valueClass = modules.requireOwnedClass(
            RuntimeModuleId(type.pluginId, type.moduleId),
            type.className,
        )
        serializer(valueClass.kotlin.createType())
    }
}

internal data class AdmittedOperationSurfaceRuntime(
    val owner: RuntimeModuleId,
    val descriptor: OperationSurfaceDescriptor,
    val serviceInterface: Class<*>,
    val dispatcherConstructor: java.lang.reflect.Constructor<*>,
    val requestEncoderConstructor: java.lang.reflect.Constructor<*>,
)

private object AdmissionRunResources : RunResources {
    override val executionDomain: ExecutionDomain = ExecutionDomain.HOST

    override fun checkConfiguration(ref: ConfigurationRef<*>, expectedValueType: PluginTypeId): FrozenRefStatus =
        error("admission resources cannot be queried")

    override fun checkArtifact(ref: ArtifactRef): FrozenRefStatus =
        error("admission resources cannot be queried")

    override fun <T : ConfigurationDocument> configuration(ref: ConfigurationRef<T>): T =
        error("admission resources cannot be opened")

    override fun artifact(ref: ArtifactRef): RunArtifact =
        error("admission resources cannot be opened")
}

private fun OperationSurfaceDeclarationModel.toApiDescriptor(): OperationSurfaceDescriptor {
    val surface = OperationSurfaceId(id.pluginId, id.localId)
    return OperationSurfaceDescriptor(
        id = surface,
        displayNameKey = displayNameKey,
        serviceInterface = serviceInterface,
        operations = operations.map { operation ->
            OperationDescriptor(
                ref = OperationRef(surface, OperationId(operation.id)),
                displayNameKey = operation.displayNameKey,
                requestType = operation.requestType.toApiType(),
                successValueType = operation.successValueType.toApiType(),
                domains = operation.domains.mapTo(linkedSetOf()) { it.toApiDomain() },
                requestSlots = operation.requestSlots.map { slot ->
                    RequestSlotDescriptor(
                        id = slot.id,
                        required = slot.required,
                        type = slot.type.toApiType(),
                        artifactKind = slot.artifactKind,
                    )
                },
            )
        },
    )
}

private fun OperationTypeModel.toApiType(): OperationType = when (this) {
    is OperationTypeModel.Builtin -> OperationType.Builtin(
        BuiltinOperationType.valueOf(kind.name),
        nullable,
    )
    is OperationTypeModel.ListType -> OperationType.ListType(element.toApiType(), nullable)
    is OperationTypeModel.StringMapType -> OperationType.StringMapType(value.toApiType(), nullable)
    is OperationTypeModel.PluginDto -> OperationType.PluginDto(id.toApiTypeId(), nullable)
    is OperationTypeModel.ConfigurationRefType -> OperationType.ConfigurationRefType(valueType.toApiTypeId(), nullable)
    is OperationTypeModel.ArtifactRefType -> OperationType.ArtifactRefType(nullable)
}

private fun com.ghostlock.plugin.core.v2.PluginTypeIdModel.toApiTypeId(): PluginTypeId =
    PluginTypeId(pluginId, moduleId, className)

private fun OperationDomainModel.toApiDomain(): ExecutionDomain = ExecutionDomain.valueOf(name)
