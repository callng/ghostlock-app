package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.*
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

internal data class AdmittedPreparationTool(
    val contribution: CoreRuntimeContribution,
    val requestClass: Class<*>,
    val requestSerializer: KSerializer<Any>,
    val reportClass: Class<*>?,
    val reportSerializer: KSerializer<Any>?,
    val constructor: java.lang.reflect.Constructor<*>,
) {
    val exactRef: ExactExtensionRef = contribution.exactRef()
}

internal data class PreparationConfigurationType(
    val type: ConfigurationType<Any>,
    val serializer: KSerializer<Any>,
)

internal data class FrozenPreparationConfiguration(
    val ref: ConfigurationRef<*>,
    val bytes: ByteArray,
    val type: PreparationConfigurationType,
)

internal data class PreparedConfigurationOutput(
    val prepared: PreparedConfiguration,
    val type: PreparationConfigurationType,
)

internal data class PreparedArtifactOutput(
    val prepared: PreparedArtifact,
    val path: Path,
)

internal interface PreparationRuntimeHooks {
    fun beforeToolConstruction() = Unit
    fun cleanup(stage: String) = Unit
    fun afterObjectsFinalizedBeforeCommit() = Unit
    fun afterCommitPublishedBeforeReturn() = Unit

    data object None : PreparationRuntimeHooks
}

internal class PreparationRunner(
    private val root: Path,
    tools: List<AdmittedPreparationTool>,
    private val services: PluginServiceRuntime,
    private val contexts: PluginRuntimeContextFactory,
    private val freezeConfiguration: (ConfigurationRef<*>) -> FrozenPreparationConfiguration,
    private val freezeArtifact: (ArtifactRef) -> ArtifactSnapshot,
    private val requireType: (ConfigurationType<*>) -> PreparationConfigurationType,
    private val publish: (
        ExactExtensionRef,
        List<PreparedConfigurationOutput>,
        List<PreparedArtifactOutput>,
        Any?,
        () -> Unit,
        (() -> Unit) -> Boolean,
    ) -> PreparationTerminal.Succeeded,
    private val recordFailure: (AdmittedPreparationTool, Throwable) -> Unit,
    private val acquireSessionLease: () -> Unit,
    private val releaseSessionLease: () -> Unit,
    private val hooks: PreparationRuntimeHooks = PreparationRuntimeHooks.None,
    private val invokeChild: (
        ExactExtensionRef,
        ExecutionDomain,
        OperationCall,
        List<FrozenPreparationConfiguration>,
        List<ArtifactSnapshot>,
    ) -> PluginRunSession,
) : PreparationManager {
    private val admitted = tools.associateBy(AdmittedPreparationTool::exactRef)
    private val publicEntries = Collections.unmodifiableList(tools.map {
        PreparationEntry(it.exactRef, it.requestClass.kotlin, it.reportClass?.kotlin)
    })
    private val sessions = LinkedHashSet<OwnedPreparationSession>()
    private val nextThread = AtomicInteger()
    private val executor: ExecutorService = Executors.newFixedThreadPool(PREPARATION_WORKERS) { task ->
        Thread(task, "ghostlock-preparation-${nextThread.incrementAndGet()}").apply { isDaemon = true }
    }
    private var closed = false

    @Synchronized
    override fun entries(): List<PreparationEntry> {
        check(!closed) { "preparation runner is closed" }
        return publicEntries
    }

    override fun start(tool: ExactExtensionRef, request: PreparationRequest): PreparationSession {
        val declaration = synchronized(this) {
            check(!closed) { "preparation runner is closed" }
            requireNotNull(admitted[tool]) { "preparation tool is not admitted" }
        }
        require(request.javaClass === declaration.requestClass) { "preparation request has the wrong exact class" }
        acquireSessionLease()
        val configurationInputs = ArrayList<FrozenPreparationConfiguration>()
        val artifactInputs = ArrayList<ArtifactSnapshot>()
        var registered = false
        try {
            val requestCopy = PREPARATION_JSON.decodeFromString(
                declaration.requestSerializer,
                PREPARATION_JSON.encodeToString(declaration.requestSerializer, request),
            ) as PreparationRequest
            require(requestCopy.javaClass === declaration.requestClass) { "preparation request round-trip changed class" }
            requestCopy.configurationInputs.distinctExactBy(
                id = { it.recordId.value },
                mismatch = "configuration input identity has conflicting values",
            ).forEach { configurationInputs += freezeConfiguration(it) }
            requestCopy.artifactInputs.distinctExactBy(
                id = ArtifactRef::id,
                mismatch = "artifact input identity has conflicting values",
            ).forEach { artifactInputs += freezeArtifact(it) }
            val session = OwnedPreparationSession(
                owner = this,
                declaration = declaration,
                request = requestCopy,
                configurationInputs = configurationInputs,
                artifactInputs = artifactInputs,
                jobRoot = root.resolve("staging/${java.util.UUID.randomUUID()}"),
            )
            synchronized(this) {
                check(!closed) { "preparation runner closed while starting a session" }
                sessions += session
                registered = true
            }
            try {
                executor.execute(session::run)
            } catch (error: Throwable) {
                synchronized(this) { sessions.remove(session) }
                registered = false
                throw error
            }
            return session
        } catch (error: Throwable) {
            artifactInputs.asReversed().forEach { snapshot -> runCatching { snapshot.close() }.exceptionOrNull()?.let(error::addSuppressed) }
            if (!registered) releaseSessionLease()
            throw error
        }
    }

    @Synchronized
    internal fun closeRunner() {
        if (closed) return
        check(sessions.isEmpty()) { "preparation runner still has active sessions" }
        executor.shutdown()
        var interrupted = false
        while (!executor.isTerminated) {
            try {
                executor.awaitTermination(5, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        closed = true
        if (interrupted) Thread.currentThread().interrupt()
    }

    private fun unregister(session: OwnedPreparationSession) {
        synchronized(this) {
            check(sessions.remove(session)) { "preparation session is not active" }
        }
        releaseSessionLease()
    }

    private inner class OwnedPreparationSession(
        private val owner: PreparationRunner,
        private val declaration: AdmittedPreparationTool,
        private val request: PreparationRequest,
        private val configurationInputs: List<FrozenPreparationConfiguration>,
        private val artifactInputs: List<ArtifactSnapshot>,
        private val jobRoot: Path,
    ) : PreparationSession {
        private val mutableState = MutableStateFlow<PreparationSessionState>(PreparationSessionState.Starting)
        private val completion = CompletableDeferred<PreparationTerminal>()
        private val nextFailureOrder = AtomicLong()
        private val recordedFailures = ConcurrentLinkedQueue<RecordedPreparationFailure>()
        private var pluginTool: PreparationTool? = null
        private var preparationContext: PreparationContextImpl? = null
        private var stopRequested = false
        private var stopDelivered = false
        private var closeRequested = false
        private var closed = false
        private var terminal: PreparationTerminal? = null
        private var stopDelivery: CompletableFuture<Void>? = null

        override val state: StateFlow<PreparationSessionState> = mutableState.asStateFlow()

        override suspend fun await(): PreparationTerminal = completion.await()

        override fun requestStop() {
            val delivery = synchronized(this) {
                if (terminal != null || stopRequested) return
                stopRequested = true
                mutableState.value = PreparationSessionState.StopRequested
                pluginTool?.takeIf { !stopDelivered }?.let { target ->
                    stopDelivered = true
                    CompletableFuture<Void>() to target
                }?.also { stopDelivery = it.first }
            }
            synchronized(this) { preparationContext }?.requestStopChildren()
            if (delivery != null) {
                try {
                    delivery.second.requestStop()
                } catch (error: Throwable) {
                    rememberFailure(error)
                } finally {
                    delivery.first.complete(null)
                }
            }
        }

        override fun close() {
            val active = synchronized(this) {
                if (closed) return
                closeRequested = true
                terminal == null
            }
            if (active) {
                requestStop()
                throw PluginDataBusyException("preparation session is still active")
            }
            synchronized(this) {
                if (closed) return
                closed = true
            }
            owner.unregister(this)
        }

        fun run() {
            var terminalResult: PreparationTerminal? = null
            try {
                terminalResult = runWorker()
            } catch (error: Throwable) {
                rememberFailure(error)
                runCatching { cleanStaging() }.exceptionOrNull()?.let(::rememberFailure)
            } finally {
                val completed = terminalResult ?: notPublishedSafely(PreparationCompletion.UNKNOWN, null)
                synchronized(this) {
                    terminal = completed
                    mutableState.value = PreparationSessionState.Terminal(completed)
                }
                completion.complete(completed)
            }
        }

        private fun runWorker(): PreparationTerminal {
            var scope: ScopedServiceContainer? = null
            var context: PreparationContextImpl? = null
            var tool: PreparationTool? = null
            var result: PreparationResult? = null
            var report: Any? = null
            var completionKind = PreparationCompletion.UNKNOWN
            try {
                Files.createDirectory(jobRoot)
                if (synchronized(this) { stopRequested || closeRequested }) {
                    completionKind = PreparationCompletion.CANCELLED
                } else {
                    hooks.beforeToolConstruction()
                    if (synchronized(this) { stopRequested || closeRequested }) {
                        completionKind = PreparationCompletion.CANCELLED
                    } else {
                        val moduleId = declaration.contribution.owner.dataRuntimeIdForPreparation()
                        scope = services.openScope(ServiceScope.PREPARATION_SESSION)
                        val pluginContext = contexts.context(moduleId, scope.runtimeScope)
                        tool = declaration.constructor.newInstance(pluginContext).unwrapPreparationTool()
                        synchronized(this) {
                            pluginTool = tool
                            if (!stopRequested && !closeRequested) mutableState.value = PreparationSessionState.Executing
                        }
                        if (synchronized(this) { stopRequested || closeRequested }) {
                            completionKind = PreparationCompletion.CANCELLED
                        } else {
                            context = PreparationContextImpl(
                                pluginContext,
                                declaration.exactRef,
                                configurationInputs,
                                artifactInputs,
                                jobRoot,
                                requireType,
                                invokeChild,
                            )
                            val stoppedBeforeRegistration = synchronized(this) {
                                preparationContext = context
                                stopRequested || closeRequested
                            }
                            if (stoppedBeforeRegistration) context.requestStopChildren()
                            val executed = tool.execute(context, request)
                            result = executed
                            completionKind = executed.completion
                            report = copyReport(executed.report)
                        }
                    }
                }
            } catch (error: Throwable) {
                rememberFailure(error.unwrapPreparationInvocation())
                completionKind = PreparationCompletion.UNKNOWN
            } finally {
                context?.closeResources(::rememberFailure)
                synchronized(this) { preparationContext = null }
                observeCleanup("context")
                synchronized(this) {
                    pluginTool = null
                    stopDelivery
                }?.let { delivery -> runCatching { delivery.join() }.exceptionOrNull()?.let(::rememberFailure) }
                closePreparation(tool, ::rememberFailure)
                observeCleanup("tool")
                closePreparation(scope, ::rememberFailure)
                observeCleanup("scope")
                artifactInputs.asReversed().forEach { closePreparation(it, ::rememberFailure) }
                observeCleanup("input-snapshots")
            }

            val terminalResult = if (
                completionKind == PreparationCompletion.SUCCESS &&
                result != null &&
                context != null &&
                recordedFailures.isEmpty()
            ) {
                try {
                    val configurationOutputs = context.requireResultConfigurations(result.configurations)
                    val artifactOutputs = context.requireResultArtifacts(result.artifacts)
                    publish(
                        declaration.exactRef,
                        configurationOutputs,
                        artifactOutputs,
                        report,
                        {
                            deleteTree(jobRoot)
                            hooks.cleanup("staging")
                        },
                        ::publishIfCurrent,
                    )
                } catch (error: Throwable) {
                    val cancelled = synchronized(this) { stopRequested || closeRequested }
                    if (!cancelled) rememberFailure(error)
                    runCatching { cleanStaging() }.exceptionOrNull()?.let(::rememberFailure)
                    observeCleanup("staging")
                    notPublishedSafely(
                        if (cancelled && recordedFailures.isEmpty()) {
                            PreparationCompletion.CANCELLED
                        } else {
                            PreparationCompletion.UNKNOWN
                        },
                        report,
                    )
                }
            } else {
                runCatching { cleanStaging() }.exceptionOrNull()?.let(::rememberFailure)
                observeCleanup("staging")
                val effective = when {
                    recordedFailures.isNotEmpty() -> PreparationCompletion.UNKNOWN
                    synchronized(this) { stopRequested || closeRequested } -> PreparationCompletion.CANCELLED
                    completionKind == PreparationCompletion.SUCCESS -> PreparationCompletion.UNKNOWN
                    else -> completionKind
                }
                notPublishedSafely(effective, report)
            }
            return terminalResult
        }

        private fun cleanStaging() {
            if (!Files.exists(jobRoot, LinkOption.NOFOLLOW_LINKS)) return
            deleteTree(jobRoot)
        }

        private fun copyReport(value: Any?): Any? {
            val expected = declaration.reportClass
            val serializer = declaration.reportSerializer
            if (expected == null) {
                require(value == null) { "preparation tool returned an undeclared report" }
                return null
            }
            require(value != null && value.javaClass === expected) { "preparation report has the wrong exact class" }
            requireNotNull(serializer)
            return PREPARATION_JSON.decodeFromString(serializer, PREPARATION_JSON.encodeToString(serializer, value))
        }

        private fun publishIfCurrent(block: () -> Unit): Boolean = synchronized(this) {
            if (stopRequested || closeRequested || terminal != null) false else {
                block()
                true
            }
        }

        private fun notPublishedSafely(
            completion: PreparationCompletion,
            report: Any? = null,
        ): PreparationTerminal.NotPublished {
            val failures = recordedFailures.sortedBy(RecordedPreparationFailure::order).map(RecordedPreparationFailure::error)
            val first = failures.firstOrNull()
            failures.drop(1).forEach { failure -> first?.let { addSuppressedSafely(it, failure) } }
            if (first != null) runCatching { recordFailure(declaration, first) }
            return PreparationTerminal.NotPublished(
                completion = if (completion == PreparationCompletion.SUCCESS) PreparationCompletion.UNKNOWN else completion,
                code = when (completion) {
                    PreparationCompletion.CANCELLED -> "cancelled"
                    PreparationCompletion.FAILED -> "tool-failed"
                    else -> "unknown-effect"
                },
                message = safePreparationMessage(first, completion.name.lowercase()),
                report = report,
            )
        }

        private fun rememberFailure(error: Throwable) {
            recordedFailures += RecordedPreparationFailure(nextFailureOrder.getAndIncrement(), error)
        }

        private fun observeCleanup(stage: String) {
            runCatching { hooks.cleanup(stage) }.exceptionOrNull()?.let(::rememberFailure)
        }
    }
}

private class PreparationContextImpl(
    override val plugin: PluginContext,
    private val tool: ExactExtensionRef,
    configurationInputs: List<FrozenPreparationConfiguration>,
    artifactInputs: List<ArtifactSnapshot>,
    private val jobRoot: Path,
    private val requireType: (ConfigurationType<*>) -> PreparationConfigurationType,
    private val invokeChild: (
        ExactExtensionRef,
        ExecutionDomain,
        OperationCall,
        List<FrozenPreparationConfiguration>,
        List<ArtifactSnapshot>,
    ) -> PluginRunSession,
) : PreparationContext {
    private val configurationInputs = java.util.List.copyOf(configurationInputs)
    private val artifactInputs = java.util.List.copyOf(artifactInputs)
    private val configurations = configurationInputs.associateBy { it.ref }
    private val artifacts = artifactInputs.associateBy(ArtifactSnapshot::ref)
    private val children = LinkedHashSet<PluginRunSession>()
    private val childOutcomes = ArrayList<OperationCallResult>()
    private val readers = LinkedHashSet<ArtifactReader>()
    private val writers = LinkedHashSet<PreparationArtifactWriterImpl>()
    private val preparedConfigurations = IdentityHashMap<PreparedConfiguration, PreparedConfigurationOutput>()
    private var nextArtifactToken = 1
    private var closed = false
    private var childrenStopped = false

    override fun invokeOperation(
        executionDomain: ExecutionDomain,
        call: OperationCall,
    ): OperationCallResult {
        val child = try {
            synchronized(this) {
                check(!closed) { "preparation context is closed" }
                if (childrenStopped) {
                    return OperationOutcome.Refused(
                        "operation.parent-stopped",
                        "preparation parent already requested stop",
                    ).also { childOutcomes += it }
                }
                invokeChild(tool, executionDomain, call, configurationInputs, artifactInputs).also(children::add)
            }
        } catch (unavailable: LocalRunRouteUnavailableException) {
            return OperationOutcome.Refused(
                "operation.route.unavailable",
                "local run route is unavailable for ${unavailable.executionDomain}",
            ).also { outcome -> synchronized(this) { childOutcomes += outcome } }
        }
        return try {
            val terminal = kotlinx.coroutines.runBlocking { child.await() }
            val primary = terminal.primaryOutcome
            val outcome = if (terminal.verdict == PluginRunVerdict.COMPLETED &&
                primary is OperationOutcome.Completed
            ) {
                primary
            } else if (primary != null && primary !is OperationOutcome.Completed) {
                primary
            } else {
                OperationOutcome.Unknown(
                    "preparation.child-runtime-failure",
                    terminal.runtimeFailure ?: "preparation child operation did not complete cleanly",
                    ExternalEffectState.UNKNOWN,
                )
            }
            outcome.also { value -> synchronized(this) { childOutcomes += value } }
        } finally {
            child.close()
            synchronized(this) { children.remove(child) }
        }
    }

    fun requestStopChildren() {
        val active = synchronized(this) {
            childrenStopped = true
            children.toList()
        }
        active.forEach(PluginRunSession::requestStop)
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> inputConfiguration(ref: ConfigurationRef<T>, type: ConfigurationType<T>): T {
        check(!closed) { "preparation context is closed" }
        val frozen = requireNotNull(configurations[ref]) { "configuration was not declared as a preparation input" }
        val admitted = requireType(type)
        require(
            admitted.type.id == frozen.type.type.id &&
                admitted.type.javaClass === frozen.type.type.javaClass &&
                admitted.type.valueClass === frozen.type.type.valueClass &&
                admitted.serializer === frozen.type.serializer,
        ) {
            "configuration input type differs"
        }
        return PREPARATION_JSON.decodeFromString(admitted.serializer, frozen.bytes.decodeToString()) as T
    }

    override fun inputArtifact(ref: ArtifactRef): ArtifactReader {
        check(!closed) { "preparation context is closed" }
        val snapshot = requireNotNull(artifacts[ref]) { "artifact was not declared as a preparation input" }
        return snapshot.source.open().also(readers::add)
    }

    override fun <T : Any> configuration(
        type: ConfigurationType<T>,
        value: T,
        selectKey: ConfigurationSelectionKey?,
        expectedSelectionRevision: Long?,
    ): PreparedConfiguration {
        check(!closed) { "preparation context is closed" }
        val admitted = requireType(type)
        require(admitted.type.valueClass.isInstance(value)) { "prepared value has the wrong exact class" }
        @Suppress("UNCHECKED_CAST")
        val anyValue = value as Any
        require(admitted.type.validate(anyValue).isEmpty()) { "prepared value does not pass validation" }
        val bytes = PREPARATION_JSON.encodeToString(admitted.serializer, anyValue).encodeToByteArray()
        return PreparedConfiguration(
            admitted.type.id,
            bytes,
            dataSha256(bytes),
            selectKey,
            expectedSelectionRevision,
        ).also { preparedConfigurations[it] = PreparedConfigurationOutput(it, admitted) }
    }

    override fun artifact(kind: String, mediaType: String): PreparationArtifactWriter {
        check(!closed) { "preparation context is closed" }
        val token = "artifact-${nextArtifactToken++}-${java.util.UUID.randomUUID().toString().replace("-", "")}"
        val writer = PreparationArtifactWriterImpl(token, kind, mediaType, jobRoot.resolve("$token.blob"))
        writers += writer
        return writer
    }

    fun requireResultConfigurations(values: List<PreparedConfiguration>): List<PreparedConfigurationOutput> {
        require(childOutcomes.all { it is OperationOutcome.Completed<*> }) {
            "preparation cannot publish after an unsuccessful child operation"
        }
        require(identitySet(values).size == values.size) { "preparation result repeats a configuration token" }
        return values.map { requireNotNull(preparedConfigurations[it]) { "configuration was not created by this context" } }
    }

    fun requireResultArtifacts(values: List<PreparedArtifact>): List<PreparedArtifactOutput> {
        require(identitySet(values).size == values.size) { "preparation result repeats an artifact token" }
        require(writers.all { it.sealedOutput != null }) {
            "preparation context contains an unsealed artifact writer"
        }
        val sealed = writers.mapNotNull(PreparationArtifactWriterImpl::sealedOutput)
        require(identitySet(values) == identitySet(sealed.map(PreparedArtifactOutput::prepared))) {
            "preparation result artifact set differs from the sealed context artifacts"
        }
        return values.map { value -> sealed.single { it.prepared === value } }
    }

    fun closeResources(recordFailure: (Throwable) -> Unit) {
        val activeChildren = synchronized(this) {
            if (closed) return
            closed = true
            children.toList().asReversed()
        }
        activeChildren.forEach { child ->
            runCatching { child.close() }.exceptionOrNull()?.let(recordFailure)
        }
        synchronized(this) { children.clear() }
        readers.toList().asReversed().forEach { closePreparation(it, recordFailure) }
        writers.toList().asReversed().forEach { closePreparation(it, recordFailure) }
        readers.clear()
    }
}

private class PreparationArtifactWriterImpl(
    private val token: String,
    private val kind: String,
    private val mediaType: String,
    private val path: Path,
) : PreparationArtifactWriter {
    private var output: OutputStream? = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    private var sealed: PreparedArtifactOutput? = null

    override fun write(buffer: ByteArray, offset: Int, length: Int) = synchronized(this) {
        require(offset >= 0 && length >= 0 && offset + length <= buffer.size) { "invalid artifact write range" }
        requireNotNull(output) { "preparation artifact writer is closed" }.write(buffer, offset, length)
    }

    override fun seal(): PreparedArtifact = synchronized(this) {
        sealed?.let { return it.prepared }
        requireNotNull(output) { "preparation artifact writer is closed" }.also { stream ->
            stream.flush()
            stream.close()
        }
        output = null
        val prepared = PreparedArtifact(token, kind, mediaType, dataSha256(Files.readAllBytes(path)))
        sealed = PreparedArtifactOutput(prepared, path)
        prepared
    }

    val sealedOutput: PreparedArtifactOutput?
        get() = synchronized(this) { sealed }

    override fun close() {
        val stream = synchronized(this) { output.also { output = null } }
        stream?.close()
        if (sealedOutput == null) Files.deleteIfExists(path)
    }
}

private fun <T : Any> identitySet(values: List<T>): Set<T> =
    Collections.newSetFromMap(IdentityHashMap<T, Boolean>()).also { it.addAll(values) }

private fun <T> List<T>.distinctExactBy(
    id: (T) -> String,
    mismatch: String,
): List<T> {
    val exact = LinkedHashMap<String, T>()
    forEach { value ->
        val key = id(value)
        val previous = exact.putIfAbsent(key, value)
        require(previous == null || previous == value) { mismatch }
    }
    return exact.values.toList()
}

private fun closePreparation(value: AutoCloseable?, recordFailure: (Throwable) -> Unit) {
    if (value == null) return
    try {
        value.close()
    } catch (error: Throwable) {
        recordFailure(error)
    }
}

private data class RecordedPreparationFailure(val order: Long, val error: Throwable)

private fun addSuppressedSafely(primary: Throwable, secondary: Throwable) {
    if (primary === secondary || primary.suppressed.any { it === secondary }) return
    runCatching { primary.addSuppressed(secondary) }
}

private fun safePreparationMessage(error: Throwable?, fallback: String): String {
    val source = runCatching { error?.message }.getOrNull()?.takeIf(String::isNotBlank)
        ?: error?.javaClass?.name
        ?: fallback
    val result = StringBuilder()
    var offset = 0
    var codePoints = 0
    while (offset < source.length && codePoints < 1000) {
        val unit = source[offset]
        if (Character.isSurrogate(unit) &&
            (!Character.isHighSurrogate(unit) || offset + 1 >= source.length ||
                !Character.isLowSurrogate(source[offset + 1]))
        ) {
            result.append('\uFFFD')
            offset++
            codePoints++
            continue
        }
        val codePoint = source.codePointAt(offset)
        val type = Character.getType(codePoint)
        if (Character.isISOControl(codePoint) ||
            type == Character.LINE_SEPARATOR.toInt() ||
            type == Character.PARAGRAPH_SEPARATOR.toInt()
        ) {
            result.append(' ')
        } else {
            result.appendCodePoint(codePoint)
        }
        offset += Character.charCount(codePoint)
        codePoints++
    }
    return result.toString().trim().ifEmpty { fallback }
}

private fun Any.unwrapPreparationTool(): PreparationTool = try {
    this as PreparationTool
} catch (error: Throwable) {
    throw IllegalStateException("preparation entry did not construct a PreparationTool", error)
}

private fun Throwable.unwrapPreparationInvocation(): Throwable =
    if (this is java.lang.reflect.InvocationTargetException) targetException else this

private fun LoadedPluginModule.dataRuntimeIdForPreparation() = RuntimeModuleId(plugin.identity.pluginId, module.id)

private val PREPARATION_JSON = Json { ignoreUnknownKeys = false }
private const val PREPARATION_WORKERS = 2
