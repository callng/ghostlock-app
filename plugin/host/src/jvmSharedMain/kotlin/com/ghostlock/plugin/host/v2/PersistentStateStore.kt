package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginFailurePhase
import com.ghostlock.plugin.api.v2.PluginStateComponent
import com.ghostlock.plugin.core.v2.StateComponentModel
import java.lang.reflect.Modifier
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Collections
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.reflect.KClass
import kotlin.reflect.full.allSupertypes
import kotlin.reflect.full.createType

data class StateComponentId(
    val pluginId: String,
    val moduleId: String,
    val stateId: String,
)

sealed interface StateComponentStatus {
    val id: StateComponentId

    data class Enabled(
        override val id: StateComponentId,
        val component: PluginStateComponent<Any>,
    ) : StateComponentStatus

    data class Disabled(
        override val id: StateComponentId,
        val failure: PluginFailure,
        val preservedStateFile: Path?,
    ) : StateComponentStatus
}

class PersistentStateStore internal constructor(
    stateRoot: Path,
    pluginSet: PluginSet,
    private val modules: PluginModuleRuntime,
    private val contexts: PluginRuntimeContextFactory,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : AutoCloseable {
    private val root = stateRoot.toAbsolutePath().normalize()
    private val json = Json { ignoreUnknownKeys = false }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val statuses = LinkedHashMap<StateComponentId, StateComponentStatus>()
    private val admittedById = LinkedHashMap<StateComponentId, AdmittedStateComponent>()
    private val collectors = ArrayList<Job>()
    private val enabledInOrder = ArrayList<PluginStateComponent<Any>>()
    private var closed = false

    init {
        runBlocking(dispatcher) {
            pluginSet.moduleOrder.forEach { loaded ->
                val moduleId = RuntimeModuleId(loaded.plugin.identity.pluginId, loaded.module.id)
                loaded.module.stateComponents.forEach { model -> open(moduleId, model) }
            }
        }
    }

    @Synchronized
    fun snapshot(): Map<StateComponentId, StateComponentStatus> =
        Collections.unmodifiableMap(statuses.toMap())

    private fun open(moduleId: RuntimeModuleId, model: StateComponentModel) {
        val id = StateComponentId(moduleId.pluginId, moduleId.moduleId, model.id)
        val path = root.resolve(moduleId.pluginId).resolve(moduleId.moduleId)
            .resolve(model.storage).resolve("${model.id}.json").normalize()
        require(path.startsWith(root)) { "state path escapes state root" }
        var constructed: PluginStateComponent<Any>? = null
        try {
            val admitted = admit(moduleId, model)
            val component = admitted.component
            constructed = component
            val initial = component.getState()
            require(admitted.stateClass.isInstance(initial)) { "default state has the wrong exact class" }
            require(component.validate(initial).isEmpty()) { "default state does not pass component validation" }
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "state path is not a regular file" }
                val restored = json.decodeFromString(
                    admitted.serializer,
                    Files.readString(path, StandardCharsets.UTF_8),
                )
                require(component.validate(restored).isEmpty()) { "restored state does not pass validation" }
                component.loadState(restored)
                require(component.getState() == restored) { "state component did not accept the restored state" }
            }
            val exposed = component
            statuses[id] = StateComponentStatus.Enabled(id, exposed)
            admittedById[id] = admitted.copy(storage = model.storage)
            enabledInOrder += exposed
            constructed = null
            collectors += scope.launch {
                component.state.collect { value -> persist(id, path, component, admitted, value) }
            }
        } catch (error: Throwable) {
            if (constructed is AutoCloseable) {
                try {
                    constructed.close()
                } catch (closeError: Throwable) {
                    error.addSuppressed(closeError)
                }
            }
            val failure = if (error is PluginFailure) error else contexts.failure(
                moduleId,
                model.id,
                PluginFailurePhase.RESTORE_STATE,
                error.unwrapStateReflection(),
            )
            statuses[id] = StateComponentStatus.Disabled(
                id,
                failure,
                path.takeIf { Files.exists(it, LinkOption.NOFOLLOW_LINKS) },
            )
        }
    }

    private fun admit(moduleId: RuntimeModuleId, model: StateComponentModel): AdmittedStateComponent {
        val implementation = modules.requireOwnedClass(moduleId, model.implementationClass)
        val stateClass = modules.requireOwnedClass(moduleId, model.stateClass)
        require(PluginStateComponent::class.java.isAssignableFrom(implementation)) {
            "state component does not implement PluginStateComponent"
        }
        val stateSupertype = implementation.kotlin.allSupertypes.singleOrNull {
            it.classifier == PluginStateComponent::class
        } ?: error("state component has no unique PluginStateComponent type")
        require(stateSupertype.arguments.single().type?.classifier == stateClass.kotlin) {
            "state component generic type differs from descriptor stateClass"
        }
        val constructors = implementation.constructors.filter { constructor ->
            Modifier.isPublic(constructor.modifiers) &&
                constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
        }
        require(constructors.size == 1 && implementation.constructors.size == 1) {
            "state component must have exactly one public (PluginContext) constructor"
        }
        @Suppress("UNCHECKED_CAST")
        val serializer = serializer((stateClass.kotlin as KClass<Any>).createType()) as KSerializer<Any>
        @Suppress("UNCHECKED_CAST")
        val component = constructors.single().newInstance(contexts.context(moduleId, null)) as PluginStateComponent<Any>
        return AdmittedStateComponent(component, stateClass, serializer)
    }

    private fun persist(
        id: StateComponentId,
        path: Path,
        component: PluginStateComponent<Any>,
        admitted: AdmittedStateComponent,
        value: Any,
    ) {
        try {
            require(admitted.stateClass.isInstance(value)) { "observed state has the wrong exact class" }
            require(component.validate(value).isEmpty()) { "observed state does not pass validation" }
            atomicWrite(path, json.encodeToString(admitted.serializer, value).encodeToByteArray())
        } catch (error: Throwable) {
            val moduleId = RuntimeModuleId(id.pluginId, id.moduleId)
            val failure = contexts.failure(
                moduleId = moduleId,
                subject = id.stateId,
                phase = PluginFailurePhase.PERSIST_STATE,
                error = error,
            )
            synchronized(this) {
                statuses[id] = StateComponentStatus.Disabled(
                    id,
                    failure,
                    path.takeIf { Files.exists(it, LinkOption.NOFOLLOW_LINKS) },
                )
            }
            throw failure
        }
    }

    override fun close() {
        val jobs = synchronized(this) {
            if (closed) return
            closed = true
            collectors.toList()
        }
        runBlocking { jobs.forEach { it.cancelAndJoin() } }
        runBlocking(dispatcher) {
            statuses.values.filterIsInstance<StateComponentStatus.Enabled>().forEach { status ->
                val id = status.id
                val modelPath = root.resolve(id.pluginId).resolve(id.moduleId)
                val admitted = admittedById.getValue(id)
                val path = modelPath.resolve(admitted.storage).resolve("${id.stateId}.json").normalize()
                runCatching { persist(id, path, status.component, admitted, status.component.getState()) }
            }
        }
        scope.cancel()
        val failures = ArrayList<Throwable>()
        enabledInOrder.asReversed().forEach { component ->
            if (component is AutoCloseable) {
                try {
                    component.close()
                } catch (error: Throwable) {
                    failures += error
                }
            }
        }
        collectors.clear()
        enabledInOrder.clear()
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more state components failed to close", failures)
        }
    }
}

private data class AdmittedStateComponent(
    val component: PluginStateComponent<Any>,
    val stateClass: Class<*>,
    val serializer: KSerializer<Any>,
    val storage: String = "",
)

private fun Throwable.unwrapStateReflection(): Throwable =
    (this as? java.lang.reflect.InvocationTargetException)?.targetException ?: this
