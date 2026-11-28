package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginFailurePhase
import com.ghostlock.plugin.api.v2.ServiceContainer
import com.ghostlock.plugin.api.v2.ServiceKey
import com.ghostlock.plugin.api.v2.ServiceScope
import com.ghostlock.plugin.api.v2.RunSessionStopHandler
import com.ghostlock.plugin.core.v2.ServiceModel
import com.ghostlock.plugin.core.v2.ModuleLoadingModel
import com.ghostlock.plugin.core.v2.ServiceScopeModel
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import java.util.Collections

internal data class RuntimeServiceScope(
    val scope: ServiceScope,
    val sequence: Long,
)

class PluginServiceRuntime internal constructor(
    pluginSet: PluginSet,
    private val modules: PluginModuleRuntime,
    private val contexts: PluginRuntimeContextFactory,
) : AutoCloseable {
    private val declarations: List<ServiceDeclaration>
    private val admissionFailures = ArrayList<PluginFailure>()
    private val rootInstances = LinkedHashMap<ServiceDeclaration, Any>()
    private val childScopes = ArrayList<ScopedServiceContainer>()
    private var nextScopeSequence = 1L
    private var closed = false

    init {
        declarations = pluginSet.moduleOrder.flatMap { loaded ->
            val moduleId = RuntimeModuleId(loaded.plugin.identity.pluginId, loaded.module.id)
            try {
                loaded.module.services.map { model -> admit(moduleId, model) }
            } catch (error: Throwable) {
                val failure = if (error is PluginFailure) error else contexts.failure(
                    moduleId,
                    "services",
                    PluginFailurePhase.VALIDATE,
                    error,
                )
                if (loaded.module.loading == ModuleLoadingModel.OPTIONAL) {
                    admissionFailures += failure
                    emptyList()
                } else {
                    throw failure
                }
            }
        }
    }

    fun failures(): List<PluginFailure> = Collections.unmodifiableList(admissionFailures.toList())

    fun view(moduleId: RuntimeModuleId): ServiceContainer = ServiceView(moduleId, null)

    internal fun hasExactService(
        moduleId: RuntimeModuleId,
        interfaceType: Class<*>,
        scope: ServiceScope,
    ): Boolean = declarations.any {
        it.moduleId == moduleId && it.interfaceType === interfaceType && it.model.scope.toApiScope() == scope
    }

    internal fun view(moduleId: RuntimeModuleId, scope: RuntimeServiceScope?): ServiceContainer =
        if (scope == null) view(moduleId) else {
            val child = childScopes.singleOrNull { it.runtimeScope == scope }
                ?: error("service scope is no longer active")
            child.view(moduleId)
        }

    @Synchronized
    fun openScope(scope: ServiceScope): ScopedServiceContainer {
        check(!closed) { "service runtime is closed" }
        require(scope != ServiceScope.HOST && scope != ServiceScope.PLUGIN) {
            "HOST and PLUGIN scopes are owned by the PluginSet runtime"
        }
        return ScopedServiceContainer(
            owner = this,
            runtimeScope = RuntimeServiceScope(scope, nextScopeSequence++),
        ).also(childScopes::add)
    }

    @Synchronized
    private fun resolve(
        requester: RuntimeModuleId,
        runtimeScope: RuntimeServiceScope?,
        key: ServiceKey<*>,
    ): Any {
        check(!closed) { "service runtime is closed" }
        val requesterLoader = modules.loader(requester.pluginId, requester.moduleId)
        val candidates = declarations.filter { declaration ->
            declaration.interfaceType === key.type &&
                runCatching { requesterLoader.loadClass(declaration.model.interfaceClass) }.getOrNull() === key.type
        }
        require(candidates.size == 1) {
            "service ${key.type.name} must resolve to exactly one visible declaration"
        }
        val declaration = candidates.single()
        val scope = declaration.model.scope.toApiScope()
        return when (scope) {
            ServiceScope.HOST, ServiceScope.PLUGIN -> rootInstances.getOrPut(declaration) {
                construct(declaration, null)
            }
            else -> {
                require(runtimeScope?.scope == scope) {
                    "service ${key.type.name} requires $scope scope"
                }
                val child = childScopes.singleOrNull { it.runtimeScope == runtimeScope }
                    ?: error("service scope is no longer active")
                child.instance(declaration) { construct(declaration, runtimeScope) }
            }
        }
    }

    private fun construct(declaration: ServiceDeclaration, scope: RuntimeServiceScope?): Any = try {
        declaration.constructor.newInstance(contexts.context(declaration.moduleId, scope))
    } catch (error: Throwable) {
        throw contexts.failure(
            declaration.moduleId,
            declaration.model.interfaceClass,
            PluginFailurePhase.CONSTRUCT,
            error.unwrapReflection(),
        )
    }

    private fun admit(moduleId: RuntimeModuleId, model: ServiceModel): ServiceDeclaration {
        val loader = modules.loader(moduleId.pluginId, moduleId.moduleId)
        try {
            val interfaceType = loader.loadClass(model.interfaceClass)
            val implementationType = modules.requireOwnedClass(moduleId, model.implementationClass)
            require(interfaceType.isAssignableFrom(implementationType)) {
                "service implementation does not implement its exact interface"
            }
            val constructors = implementationType.constructors.filter { constructor ->
                Modifier.isPublic(constructor.modifiers) &&
                    constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
            }
            require(constructors.size == 1 && implementationType.constructors.size == 1) {
                "service implementation must have exactly one public (PluginContext) constructor"
            }
            return ServiceDeclaration(
                moduleId,
                model,
                interfaceType,
                constructors.single(),
            )
        } catch (error: Throwable) {
            throw contexts.failure(moduleId, model.interfaceClass, PluginFailurePhase.VALIDATE, error)
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val failures = ArrayList<Throwable>()
        childScopes.asReversed().forEach { child -> child.closeInto(failures) }
        rootInstances.values.toList().asReversed().forEach { instance -> closeInstance(instance, failures) }
        childScopes.clear()
        rootInstances.clear()
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more services failed to close", failures)
        }
    }

    internal inner class ServiceView(
        private val requester: RuntimeModuleId,
        private val runtimeScope: RuntimeServiceScope?,
    ) : ServiceContainer {
        override fun <T : Any> service(key: ServiceKey<T>): T =
            requireNotNull(key.type.cast(resolve(requester, runtimeScope, key)))
    }

    @Synchronized
    internal fun closeScope(scope: ScopedServiceContainer) {
        val failures = ArrayList<Throwable>()
        if (!scope.closeInto(failures)) return
        childScopes.remove(scope)
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more scoped services failed to close", failures)
        }
    }
}

class ScopedServiceContainer internal constructor(
    private val owner: PluginServiceRuntime,
    internal val runtimeScope: RuntimeServiceScope,
) : AutoCloseable {
    private val instances = LinkedHashMap<ServiceDeclaration, Any>()
    private var closed = false
    private var stopping = false

    internal fun view(moduleId: RuntimeModuleId): ServiceContainer = owner.ServiceView(moduleId, runtimeScope)

    @Synchronized
    internal fun instance(declaration: ServiceDeclaration, factory: () -> Any): Any {
        check(!closed && !stopping) { "service scope is stopping or closed" }
        return instances.getOrPut(declaration, factory)
    }

    internal fun requestStopHandlers(): List<Throwable> {
        val handlers = synchronized(this) {
            if (closed) return emptyList()
            stopping = true
            instances.values.filterIsInstance<RunSessionStopHandler>().toList().asReversed()
        }
        val failures = ArrayList<Throwable>()
        handlers.forEach { handler ->
            try {
                handler.requestStop()
            } catch (error: Throwable) {
                failures += error
            }
        }
        return failures
    }

    override fun close() {
        owner.closeScope(this)
    }

    internal fun closeInto(failures: MutableList<Throwable>): Boolean {
        val acquired = synchronized(this) {
            if (closed) return@synchronized null
            closed = true
            instances.values.toList().asReversed().also { instances.clear() }
        } ?: return false
        acquired.forEach { instance -> closeInstance(instance, failures) }
        return true
    }
}

internal data class ServiceDeclaration(
    val moduleId: RuntimeModuleId,
    val model: ServiceModel,
    val interfaceType: Class<*>,
    val constructor: Constructor<*>,
)

private fun ServiceScopeModel.toApiScope(): ServiceScope = ServiceScope.valueOf(name)

private fun closeInstance(instance: Any, failures: MutableList<Throwable>) {
    if (instance !is AutoCloseable) return
    try {
        instance.close()
    } catch (error: Throwable) {
        failures += error
    }
}

private fun Throwable.unwrapReflection(): Throwable =
    (this as? java.lang.reflect.InvocationTargetException)?.targetException ?: this
