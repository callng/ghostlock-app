package com.ghostlock.plugin.host.v2

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.remember
import com.ghostlock.plugin.api.v2.ArtifactManager
import com.ghostlock.plugin.api.v2.ConfigurationManager
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginFailure
import com.ghostlock.plugin.api.v2.PluginFailurePhase
import com.ghostlock.plugin.api.v2.PreparationManager
import com.ghostlock.plugin.api.v2.ServiceScope
import com.ghostlock.plugin.core.v2.BackendExtensionBeanModel
import com.ghostlock.plugin.core.v2.CustomExecutorBeanModel
import com.ghostlock.plugin.core.v2.ModuleLoadingModel
import com.ghostlock.plugin.ui.v2.BackendRunDraft
import com.ghostlock.plugin.ui.v2.BackendUiContext
import com.ghostlock.plugin.ui.v2.BackendUiFactory
import com.ghostlock.plugin.ui.v2.BackendUiSession
import com.ghostlock.plugin.ui.v2.CustomRunDraft
import com.ghostlock.plugin.ui.v2.CustomUiFactory
import com.ghostlock.plugin.ui.v2.CustomUiSession
import com.ghostlock.plugin.ui.v2.PluginNavigation
import com.ghostlock.plugin.ui.v2.PluginUiContext
import java.lang.reflect.Constructor
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.util.Collections

enum class PluginUiRole {
    BACKEND,
    CUSTOM,
}

data class PluginUiEntry(
    val role: PluginUiRole,
    val exactRef: ExactExtensionRef,
)

sealed interface PluginUiSession : AutoCloseable {
    val entry: PluginUiEntry
}

interface BackendPluginUiSession : PluginUiSession {
    suspend fun buildRunDraft(): BackendRunDraft
}

interface CustomPluginUiSession : PluginUiSession {
    suspend fun buildRunDraft(): CustomRunDraft
}

class PluginUiBusyException(message: String) : IllegalStateException(message)

class PluginUiHost private constructor(
    private val owner: PluginRuntimeSet,
    private val extensions: PluginExtensionRuntime,
    private val services: PluginServiceRuntime,
    private val contexts: PluginRuntimeContextFactory,
    internal val dataRuntime: PluginDataRuntime,
    private val navigation: PluginNavigation,
    admissions: List<UiAdmission>,
    failures: List<PluginFailure>,
) : AutoCloseable {
    private val admissionByRef = admissions.associateBy(UiAdmission::entryRef)
    private val publicEntries = Collections.unmodifiableList(admissions.map(UiAdmission::entry))
    private val admissionFailures = Collections.unmodifiableList(failures.toList())
    private val sessions = LinkedHashSet<OwnedUiSession>()
    private var activeOpenCalls = 0
    private var state = OwnerState.OPEN

    fun entries(): List<PluginUiEntry> = synchronized(this) {
        requireOpen("list UI entries")
        publicEntries
    }

    fun failures(): List<PluginFailure> = synchronized(this) {
        requireOpen("list UI failures")
        admissionFailures
    }

    fun open(exactRef: ExactExtensionRef): PluginUiSession {
        val admission = synchronized(this) {
            requireOpen("open a UI session")
            extensions.requireCoreContribution(exactRef)
            val selected = requireNotNull(admissionByRef[exactRef]) {
                "exact extension reference is not an admitted UI entry"
            }
            activeOpenCalls++
            selected
        }
        var scope: ScopedServiceContainer? = null
        var pluginSession: AutoCloseable? = null
        try {
            val moduleId = admission.contribution.owner.uiRuntimeId()
            scope = services.openScope(ServiceScope.UI_SESSION)
            val pluginContext = contexts.context(moduleId, scope.runtimeScope)
            val factory = admission.constructor.newInstance(pluginContext).unwrapFactory()
            val owned = when (admission.role) {
                PluginUiRole.BACKEND -> {
                    val delegate = (factory as BackendUiFactory).create(
                        BackendUiContextImpl(
                            plugin = pluginContext,
                            extension = exactRef,
                            configurations = dataRuntime.configurations(exactRef),
                            artifacts = dataRuntime.artifacts,
                            preparations = dataRuntime.preparations,
                            navigation = navigation,
                        ),
                    )
                    pluginSession = delegate
                    OwnedBackendSession(this, admission.entry, delegate, scope)
                }
                PluginUiRole.CUSTOM -> {
                    val delegate = (factory as CustomUiFactory).create(
                        PluginUiContextImpl(
                            plugin = pluginContext,
                            extension = exactRef,
                            configurations = dataRuntime.configurations(exactRef),
                            artifacts = dataRuntime.artifacts,
                            preparations = dataRuntime.preparations,
                            navigation = navigation,
                        ),
                    )
                    pluginSession = delegate
                    OwnedCustomSession(this, admission.entry, delegate, scope)
                }
            }
            synchronized(this) {
                require(state == OwnerState.OPEN) { "UI Host closed while opening a session" }
                sessions += owned
            }
            pluginSession = null
            scope = null
            return owned
        } catch (error: Throwable) {
            val original = error.unwrapInvocation()
            closeAcquired(pluginSession, scope, original)
            throw original
        } finally {
            synchronized(this) { activeOpenCalls-- }
        }
    }

    internal suspend fun <T> withBackendDraft(
        session: BackendPluginUiSession,
        block: suspend (PluginUiEntry, BackendRunDraft) -> T,
    ): T {
        val owned = requireOwned(session)
        require(owned is OwnedBackendSession) { "UI session is not a backend session" }
        return owned.withDraft(block)
    }

    @Composable
    fun Content(session: PluginUiSession) {
        val owned = requireOwned(session)
        val attachment = remember(owned) { owned.reserveAttachment() }
        DisposableEffect(attachment) {
            onDispose { attachment.close() }
        }
        owned.pluginContent()
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                OwnerState.CLOSED -> return
                OwnerState.CLOSING -> throw PluginUiBusyException("UI Host close is already in progress")
                OwnerState.OPEN -> Unit
            }
            if (activeOpenCalls != 0 || sessions.isNotEmpty()) {
                throw PluginUiBusyException(
                    "UI Host still has $activeOpenCalls open call(s) and ${sessions.size} active session(s)",
                )
            }
            state = OwnerState.CLOSING
        }
        owner.uiHostClosed(this)
    }

    internal fun sessionClosed(session: OwnedUiSession) {
        synchronized(this) {
            check(session in sessions) { "UI session is not owned by this Host" }
            check(sessions.remove(session))
            session.finishClose()
        }
    }

    internal fun runtimeUnregistered() = synchronized(this) {
        check(state == OwnerState.CLOSING) { "UI Host was not closing during runtime unregister" }
        state = OwnerState.CLOSED
        dataRuntime.releaseUiLease()
    }

    private fun requireOwned(session: PluginUiSession): OwnedUiSession {
        val owned = session as? OwnedUiSession
            ?: throw IllegalArgumentException("UI session was not created by this Host")
        synchronized(this) {
            requireOpen("compose plugin UI")
            require(owned.host === this && owned in sessions) { "UI session belongs to another Host" }
        }
        return owned
    }

    private fun requireOpen(action: String) {
        check(state == OwnerState.OPEN) { "cannot $action after UI Host close begins" }
    }

    companion object {
        internal fun open(
            owner: PluginRuntimeSet,
            modules: PluginModuleRuntime,
            extensions: PluginExtensionRuntime,
            services: PluginServiceRuntime,
            contexts: PluginRuntimeContextFactory,
            dataRuntime: PluginDataRuntime,
            navigation: PluginNavigation,
        ): PluginUiHost {
            val failures = ArrayList<PluginFailure>()
            val contributions = listOf(BACKEND_POINT, CUSTOM_POINT)
                .flatMap(extensions::coreContributions)
                .sortedWith(compareBy(CoreRuntimeContribution::moduleIndex, CoreRuntimeContribution::declarationIndex))
            val admissions = contributions.mapNotNull { contribution ->
                try {
                    admit(modules, contribution)
                } catch (error: Throwable) {
                    val failure = contexts.failure(
                        contribution.owner.uiRuntimeId(),
                        "${contribution.model.point}/${contribution.model.id}",
                        PluginFailurePhase.VALIDATE,
                        error.unwrapInvocation(),
                    )
                    if (contribution.owner.module.loading == ModuleLoadingModel.OPTIONAL) {
                        failures += failure
                        null
                    } else {
                        throw failure
                    }
                }
            }
            require(admissions.map(UiAdmission::entryRef).toSet().size == admissions.size) {
                "duplicate admitted UI exact reference"
            }
            return PluginUiHost(
                owner,
                extensions,
                services,
                contexts,
                dataRuntime,
                navigation,
                admissions,
                failures,
            )
        }

        private fun admit(
            modules: PluginModuleRuntime,
            contribution: CoreRuntimeContribution,
        ): UiAdmission {
            val moduleId = contribution.owner.uiRuntimeId()
            val (role, factoryName, factoryInterface) = when (val properties = contribution.properties) {
                is BackendExtensionBeanModel -> Triple(
                    PluginUiRole.BACKEND,
                    properties.uiFactoryClass,
                    BackendUiFactory::class.java,
                )
                is CustomExecutorBeanModel -> Triple(
                    PluginUiRole.CUSTOM,
                    properties.uiFactoryClass,
                    CustomUiFactory::class.java,
                )
                else -> error("non-UI core contribution reached UI admission")
            }
            val implementation = modules.requireOwnedClass(moduleId, factoryName)
            require(factoryInterface.isAssignableFrom(implementation)) {
                "$factoryName does not implement the exact ${factoryInterface.name}"
            }
            val constructors = implementation.constructors.filter { constructor ->
                Modifier.isPublic(constructor.modifiers) &&
                    constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
            }
            require(constructors.size == 1 && implementation.constructors.size == 1) {
                "$factoryName must have exactly one public (PluginContext) constructor"
            }
            return UiAdmission(contribution, role, constructors.single())
        }
    }
}

private data class UiAdmission(
    val contribution: CoreRuntimeContribution,
    val role: PluginUiRole,
    val constructor: Constructor<*>,
) {
    val entryRef: ExactExtensionRef = contribution.exactRef()
    val entry = PluginUiEntry(role, entryRef)
}

private enum class OwnerState {
    OPEN,
    CLOSING,
    CLOSED,
}

internal abstract class OwnedUiSession(
    val host: PluginUiHost,
    final override val entry: PluginUiEntry,
    private val pluginSession: AutoCloseable,
    private val scope: ScopedServiceContainer,
) : PluginUiSession {
    private var state = OwnerState.OPEN
    private var draftCalls = 0
    private var attachments = 0

    fun reserveAttachment(): UiAttachmentLease = synchronized(this) {
        requireOpen("attach plugin UI")
        attachments++
        UiAttachmentLease(this)
    }

    fun releaseAttachment() = synchronized(this) {
        check(attachments > 0) { "attachment lease underflow" }
        attachments--
    }

    @Composable
    abstract fun pluginContent()

    protected suspend fun <T> buildDraft(block: suspend () -> T): T {
        synchronized(this) {
            requireOpen("build a run draft")
            draftCalls++
        }
        try {
            val result = block()
            synchronized(this) { requireOpen("publish a run draft") }
            return result
        } finally {
            synchronized(this) {
                check(draftCalls > 0) { "draft lease underflow" }
                draftCalls--
            }
        }
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                OwnerState.CLOSED -> return
                OwnerState.CLOSING -> throw PluginUiBusyException("UI session close is already in progress")
                OwnerState.OPEN -> Unit
            }
            if (attachments != 0 || draftCalls != 0) {
                throw PluginUiBusyException(
                    "UI session has $attachments attachment/render lease(s) and $draftCalls draft call(s)",
                )
            }
            state = OwnerState.CLOSING
        }
        val failures = ArrayList<Throwable>()
        closeInto(pluginSession, failures)
        closeInto(scope, failures)
        host.sessionClosed(this)
        if (failures.isNotEmpty()) {
            val primary = failures.first()
            failures.drop(1).forEach(primary::addSuppressed)
            throw primary
        }
    }

    private fun requireOpen(action: String) {
        check(state == OwnerState.OPEN) { "cannot $action after UI session close begins" }
    }

    fun finishClose() = synchronized(this) {
        check(state == OwnerState.CLOSING) { "UI session was not closing during Host unregister" }
        state = OwnerState.CLOSED
    }
}

private class OwnedBackendSession(
    host: PluginUiHost,
    entry: PluginUiEntry,
    private val delegate: BackendUiSession,
    scope: ScopedServiceContainer,
) : OwnedUiSession(host, entry, delegate, scope), BackendPluginUiSession {
    @Composable
    override fun pluginContent() = delegate.Content()

    override suspend fun buildRunDraft(): BackendRunDraft = buildDraft(delegate::buildRunDraft)

    suspend fun <T> withDraft(block: suspend (PluginUiEntry, BackendRunDraft) -> T): T =
        buildDraft { block(entry, delegate.buildRunDraft()) }
}

private class OwnedCustomSession(
    host: PluginUiHost,
    entry: PluginUiEntry,
    private val delegate: CustomUiSession,
    scope: ScopedServiceContainer,
) : OwnedUiSession(host, entry, delegate, scope), CustomPluginUiSession {
    @Composable
    override fun pluginContent() = delegate.Content()

    override suspend fun buildRunDraft(): CustomRunDraft = buildDraft(delegate::buildRunDraft)
}

internal class UiAttachmentLease(
    private val owner: OwnedUiSession,
) : RememberObserver, AutoCloseable {
    private var closed = false

    override fun onRemembered() = Unit

    override fun onForgotten() = close()

    override fun onAbandoned() = close()

    override fun close() {
        val release = synchronized(this) {
            if (closed) false else {
                closed = true
                true
            }
        }
        if (release) owner.releaseAttachment()
    }
}

private data class BackendUiContextImpl(
    override val plugin: PluginContext,
    override val extension: ExactExtensionRef,
    override val configurations: ConfigurationManager,
    override val artifacts: ArtifactManager,
    override val preparations: PreparationManager,
    override val navigation: PluginNavigation,
) : BackendUiContext

private data class PluginUiContextImpl(
    override val plugin: PluginContext,
    override val extension: ExactExtensionRef,
    override val configurations: ConfigurationManager,
    override val artifacts: ArtifactManager,
    override val preparations: PreparationManager,
    override val navigation: PluginNavigation,
) : PluginUiContext

private fun Any?.unwrapFactory(): Any = requireNotNull(this) { "UI factory constructor returned null" }

private fun Throwable.unwrapInvocation(): Throwable =
    (this as? InvocationTargetException)?.targetException ?: this

private fun closeAcquired(
    pluginSession: AutoCloseable?,
    scope: ScopedServiceContainer?,
    original: Throwable,
) {
    listOfNotNull(pluginSession, scope).forEach { owner ->
        try {
            owner.close()
        } catch (cleanup: Throwable) {
            original.addSuppressed(cleanup)
        }
    }
}

private fun closeInto(owner: AutoCloseable, failures: MutableList<Throwable>) {
    try {
        owner.close()
    } catch (error: Throwable) {
        failures += error
    }
}

private fun LoadedPluginModule.uiRuntimeId(): RuntimeModuleId =
    RuntimeModuleId(plugin.identity.pluginId, module.id)

private const val BACKEND_POINT = "ghostlock.backend"
private const val CUSTOM_POINT = "ghostlock.customExecutor"
