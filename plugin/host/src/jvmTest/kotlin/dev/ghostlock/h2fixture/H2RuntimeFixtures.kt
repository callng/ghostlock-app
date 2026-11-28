package dev.ghostlock.h2fixture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.ghostlock.plugin.api.v2.ArtifactRef
import com.ghostlock.plugin.api.v2.ConfigurationIssue
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationExporter
import com.ghostlock.plugin.api.v2.ConfigurationImporter
import com.ghostlock.plugin.api.v2.ConfigurationType
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import com.ghostlock.plugin.api.v2.ConfigurationSelectionKey
import com.ghostlock.plugin.api.v2.ArtifactReader
import com.ghostlock.plugin.api.v2.ArtifactWriter
import com.ghostlock.plugin.api.v2.ExportResult
import com.ghostlock.plugin.api.v2.ImportResult
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.PluginStateComponent
import com.ghostlock.plugin.api.v2.ExecutionDomain
import com.ghostlock.plugin.api.v2.ExtensionPointName
import com.ghostlock.plugin.api.v2.OperationCall
import com.ghostlock.plugin.api.v2.OperationCallResult
import com.ghostlock.plugin.api.v2.OperationDescriptor
import com.ghostlock.plugin.api.v2.OperationDispatcher
import com.ghostlock.plugin.api.v2.EncodedOperationRequest
import com.ghostlock.plugin.api.v2.OperationId
import com.ghostlock.plugin.api.v2.OperationOutcome
import com.ghostlock.plugin.api.v2.OperationRef
import com.ghostlock.plugin.api.v2.OperationRequestEncoder
import com.ghostlock.plugin.api.v2.OperationSurfaceDescriptor
import com.ghostlock.plugin.api.v2.OperationSurfaceId
import com.ghostlock.plugin.api.v2.OperationType
import com.ghostlock.plugin.api.v2.OperationValue
import com.ghostlock.plugin.api.v2.PluginTypeId
import com.ghostlock.plugin.api.v2.PreparationCompletion
import com.ghostlock.plugin.api.v2.PreparationContext
import com.ghostlock.plugin.api.v2.PreparationRequest
import com.ghostlock.plugin.api.v2.PreparationResult
import com.ghostlock.plugin.api.v2.PreparationTool
import com.ghostlock.plugin.api.v2.RunResources
import com.ghostlock.plugin.api.v2.RunSessionStopHandler
import com.ghostlock.plugin.api.v2.ServiceKey
import com.ghostlock.plugin.api.v2.StateIssue
import com.ghostlock.plugin.ui.v2.BackendRunDraft
import com.ghostlock.plugin.ui.v2.BackendUiContext
import com.ghostlock.plugin.ui.v2.BackendUiSession
import com.ghostlock.plugin.ui.v2.CustomRunDraft
import com.ghostlock.plugin.ui.v2.CustomUiSession
import com.ghostlock.plugin.ui.v2.PluginUiContext
import com.ghostlock.plugin.ui.v2.SurfaceSelection
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable

interface OwnerContract {
    fun value(): String
}

interface OwnerPoint {
    fun source(): String
}

@Serializable
data class ProviderBean(val label: String)

@Serializable
data class Profile(val cpu: Int)

@Serializable
data class OptionalProfile(val cpu: Int)

class ProfileType(@Suppress("UNUSED_PARAMETER") context: PluginContext) : ConfigurationType<Profile> {
    override val id = ConfigurationTypeId("dev.ghostlock.h2fixture", "profile")
    override val valueClass = Profile::class
    override fun validate(value: Profile): List<ConfigurationIssue> =
        if (value.cpu >= 0) emptyList() else listOf(ConfigurationIssue("cpu.invalid", "cpu must not be negative"))
}

class WrongProfileType(@Suppress("UNUSED_PARAMETER") context: PluginContext) : ConfigurationType<Profile> {
    override val id = ConfigurationTypeId("dev.ghostlock.h2fixture", "different")
    override val valueClass = Profile::class
    override fun validate(value: Profile): List<ConfigurationIssue> = emptyList()
}

class OptionalProfileType(@Suppress("UNUSED_PARAMETER") context: PluginContext) : ConfigurationType<OptionalProfile> {
    override val id = ConfigurationTypeId("dev.ghostlock.h2fixture", "optionalProfile")
    override val valueClass = OptionalProfile::class
    override fun validate(value: OptionalProfile): List<ConfigurationIssue> = emptyList()
}

class OptionalProfileImporter(context: PluginContext) : ConfigurationImporter<OptionalProfile> {
    override val type = OptionalProfileType(context)
    override suspend fun import(input: ArtifactReader): ImportResult<OptionalProfile> =
        ImportResult.Success(OptionalProfile(1), "optional profile")
}

class ProfileImporter(context: PluginContext) : ConfigurationImporter<Profile> {
    override val type = ProfileType(context)
    override suspend fun import(input: ArtifactReader): ImportResult<Profile> {
        val buffer = ByteArray(input.size.toInt())
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count < 0) break
            offset += count
        }
        return ImportResult.Success(Profile(buffer.decodeToString().toInt()), "imported profile")
    }
}

class ProfileExporter(context: PluginContext) : ConfigurationExporter<Profile> {
    override val type = ProfileType(context)
    override suspend fun export(value: Profile, output: ArtifactWriter): ExportResult {
        val bytes = value.cpu.toString().encodeToByteArray()
        output.write(bytes, 0, bytes.size)
        return ExportResult.Success(bytes.size.toLong())
    }
}

@Serializable
data class PreparationRequestFixture(
    override val configurationInputs: List<ConfigurationRef<Profile>>,
    override val artifactInputs: List<ArtifactRef>,
    val outputCpu: Int,
    val expectedSelectionRevision: Long? = null,
    val mode: String = "success",
) : PreparationRequest

@Serializable
data class PreparationReport(val message: String)

class PreparationToolFixture(private val constructorContext: PluginContext) : PreparationTool {
    private var activeMode: String = ""

    override fun execute(context: PreparationContext, request: Any): PreparationResult {
        check(context.plugin === constructorContext)
        val actual = request as PreparationRequestFixture
        activeMode = actual.mode
        RuntimeEvents.preparationExecuteCount.incrementAndGet()
        RuntimeEvents.events += "preparation-execute"
        context.plugin.services.service(ServiceKey(PreparationScopedService::class.java)).identity()
        if (actual.mode == "throw") error("preparation execute failure")
        if (actual.mode == "throw-empty") throw IllegalStateException("")
        if (actual.mode == "throw-control") throw IllegalStateException("bad\nmessage")
        if (actual.mode == "throw-message-getter") throw ThrowingMessageException()
        if (actual.mode.startsWith("block-")) RuntimeEvents.blockPreparationUntilReleased()
        actual.configurationInputs.forEach { ref -> context.inputConfiguration(ref, ProfileType(context.plugin)) }
        actual.artifactInputs.forEach { ref ->
            val reader = context.inputArtifact(ref)
            val buffer = ByteArray(reader.size.toInt())
            if (buffer.isNotEmpty()) reader.read(buffer, 0, buffer.size)
            if (actual.mode != "leak-context") reader.close()
        }
        if (actual.mode in setOf("child", "child-cleanup-fail", "block-child")) {
            val surface = OperationSurfaceId("dev.ghostlock.h2fixture", "attack")
            val outcome = context.invokeOperation(
                ExecutionDomain.HOST,
                OperationCall(
                    OperationRef(surface, OperationId("run")),
                    OperationValue.ObjectValue(
                        mapOf(
                            "cpu" to OperationValue.SignedIntegerValue(actual.outputCpu.toString()),
                            "attempts" to OperationValue.SignedIntegerValue("20"),
                            "inputs" to OperationValue.Null,
                        ),
                    ),
                ),
            )
            RuntimeEvents.events += "preparation-child:${outcome::class.java.simpleName}"
        }
        if (actual.mode == "failed") {
            return PreparationResult(PreparationCompletion.FAILED, emptyList(), emptyList(), PreparationReport("failed"))
        }
        val selection = actual.expectedSelectionRevision?.let {
            ConfigurationSelectionKey(
                backend = com.ghostlock.plugin.api.v2.StableExtensionRef(
                    constructorContext.plugin.id,
                    constructorContext.module.id,
                    "ghostlock.backend",
                    "backend",
                ),
                slotId = "profile",
            )
        }
        val preparedConfiguration = context.configuration(
            ProfileType(context.plugin),
            Profile(actual.outputCpu),
            selection,
            actual.expectedSelectionRevision,
        )
        val writer = context.artifact("prepared.kernel", "application/octet-stream")
        val bytes = "prepared-${actual.outputCpu}".encodeToByteArray()
        writer.write(bytes, 0, bytes.size)
        val preparedArtifact = when (actual.mode) {
            "unsealed-artifact" -> null
            "closed-unsealed-artifact" -> {
                writer.close()
                null
            }
            else -> writer.seal()
        }
        val returnedConfigurations = when (actual.mode) {
            "forged-configuration" -> listOf(preparedConfiguration.copy())
            "duplicate-selection" -> listOf(
                preparedConfiguration,
                context.configuration(
                    ProfileType(context.plugin),
                    Profile(actual.outputCpu + 1),
                    selection,
                    actual.expectedSelectionRevision,
                ),
            )
            else -> listOf(preparedConfiguration)
        }
        val returnedArtifacts = if (actual.mode in setOf(
                "missing-artifact", "unsealed-artifact", "closed-unsealed-artifact",
            )
        ) {
            emptyList()
        } else {
            listOf(requireNotNull(preparedArtifact))
        }
        val report: Any = if (actual.mode == "wrong-report") {
            "wrong"
        } else {
            PreparationReport("prepared-${actual.outputCpu}")
        }
        return PreparationResult(
            PreparationCompletion.SUCCESS,
            returnedConfigurations,
            returnedArtifacts,
            report,
        )
    }

    override fun requestStop() {
        RuntimeEvents.preparationStopCount.incrementAndGet()
        RuntimeEvents.events += "preparation-stop"
        RuntimeEvents.releasePreparation()
        when (activeMode) {
            "block-stop-tool-fail" -> error("preparation stop failure")
            "block-shared-fail" -> throw RuntimeEvents.sharedPreparationFailure
        }
    }

    override fun close() {
        RuntimeEvents.events += "preparation-tool-close"
        if (activeMode == "block-shared-fail") throw RuntimeEvents.sharedPreparationFailure
        if (RuntimeEvents.failPreparationToolClose || activeMode == "block-stop-tool-fail") {
            error("preparation tool close failure")
        }
    }

    private class ThrowingMessageException : RuntimeException() {
        override val message: String
            get() = error("message getter failure")
    }
}

interface ScopedService {
    fun identity(): Int
}

interface HostScopedService : ScopedService
interface PluginScopedService : ScopedService
interface PreparationScopedService : ScopedService
interface RunScopedService : ScopedService

object RuntimeEvents {
    val events = CopyOnWriteArrayList<String>()
    val nextIdentity = AtomicInteger()
    var failExtensionClose = false
    var failServiceClose = false
    var blockServiceConstruction = false
    var failContent = false
    var failDraft = false
    var failUiSessionClose = false
    var failSessionCreate = false
    var blockDraft = false
    var cancelDraft = false
    var blockUiSessionClose = false
    var blockUiDispose = false
    var blockServiceClose = false
    val preparationExecuteCount = AtomicInteger()
    val preparationStopCount = AtomicInteger()
    var failPreparationToolClose = false
    val sharedPreparationFailure = IllegalStateException("shared preparation failure")
    private var preparationStarted = CountDownLatch(1)
    private var releasePreparation = CountDownLatch(1)
    private var serviceConstructionStarted = CountDownLatch(1)
    private var releaseServiceConstruction = CountDownLatch(1)
    private var draftStarted = CountDownLatch(1)
    private var releaseDraft = CountDownLatch(1)
    private var uiSessionCloseStarted = CountDownLatch(1)
    private var releaseUiSessionClose = CountDownLatch(1)
    private var uiDisposeStarted = CountDownLatch(1)
    private var releaseUiDispose = CountDownLatch(1)
    private var serviceCloseStarted = CountDownLatch(1)
    private var releaseServiceClose = CountDownLatch(1)

    fun resetServiceConstructionBarrier() {
        serviceConstructionStarted = CountDownLatch(1)
        releaseServiceConstruction = CountDownLatch(1)
        blockServiceConstruction = true
    }

    fun awaitServiceConstruction(): Boolean = serviceConstructionStarted.await(5, TimeUnit.SECONDS)

    fun releaseServiceConstruction() {
        releaseServiceConstruction.countDown()
    }

    fun blockIfRequested() {
        if (!blockServiceConstruction) return
        serviceConstructionStarted.countDown()
        check(releaseServiceConstruction.await(5, TimeUnit.SECONDS)) { "service construction release timed out" }
        blockServiceConstruction = false
    }

    fun resetUi() {
        events.clear()
        failContent = false
        failDraft = false
        failUiSessionClose = false
        failSessionCreate = false
        blockDraft = false
        cancelDraft = false
        blockUiSessionClose = false
        blockUiDispose = false
        draftStarted = CountDownLatch(1)
        releaseDraft = CountDownLatch(1)
        uiSessionCloseStarted = CountDownLatch(1)
        releaseUiSessionClose = CountDownLatch(1)
        uiDisposeStarted = CountDownLatch(1)
        releaseUiDispose = CountDownLatch(1)
        blockServiceClose = false
        serviceCloseStarted = CountDownLatch(1)
        releaseServiceClose = CountDownLatch(1)
    }

    fun resetPreparation() {
        events.clear()
        preparationExecuteCount.set(0)
        preparationStopCount.set(0)
        failPreparationToolClose = false
        preparationStarted = CountDownLatch(1)
        releasePreparation = CountDownLatch(1)
    }

    fun blockPreparationUntilReleased() {
        preparationStarted.countDown()
        check(releasePreparation.await(5, TimeUnit.SECONDS)) { "preparation release timed out" }
    }

    fun awaitPreparation(): Boolean = preparationStarted.await(5, TimeUnit.SECONDS)

    fun releasePreparation() = releasePreparation.countDown()

    fun resetDraftBarrier() {
        draftStarted = CountDownLatch(1)
        releaseDraft = CountDownLatch(1)
        blockDraft = true
    }

    fun resetDraftCancellation() {
        draftStarted = CountDownLatch(1)
        cancelDraft = true
    }

    fun awaitDraft(): Boolean = draftStarted.await(5, TimeUnit.SECONDS)

    fun releaseDraft() = releaseDraft.countDown()

    fun blockDraftIfRequested() {
        if (!blockDraft) return
        draftStarted.countDown()
        check(releaseDraft.await(5, TimeUnit.SECONDS)) { "draft release timed out" }
        blockDraft = false
    }

    suspend fun cancelDraftIfRequested() {
        if (!cancelDraft) return
        draftStarted.countDown()
        awaitCancellation()
    }

    fun resetUiSessionCloseBarrier() {
        uiSessionCloseStarted = CountDownLatch(1)
        releaseUiSessionClose = CountDownLatch(1)
        blockUiSessionClose = true
    }

    fun awaitUiSessionClose(): Boolean = uiSessionCloseStarted.await(5, TimeUnit.SECONDS)

    fun releaseUiSessionClose() = releaseUiSessionClose.countDown()

    fun blockUiSessionCloseIfRequested() {
        if (!blockUiSessionClose) return
        uiSessionCloseStarted.countDown()
        check(releaseUiSessionClose.await(5, TimeUnit.SECONDS)) { "UI session close release timed out" }
        blockUiSessionClose = false
    }

    fun resetUiDisposeBarrier() {
        uiDisposeStarted = CountDownLatch(1)
        releaseUiDispose = CountDownLatch(1)
        blockUiDispose = true
    }

    fun awaitUiDispose(): Boolean = uiDisposeStarted.await(5, TimeUnit.SECONDS)

    fun releaseUiDispose() = releaseUiDispose.countDown()

    fun blockUiDisposeIfRequested() {
        if (!blockUiDispose) return
        uiDisposeStarted.countDown()
        check(releaseUiDispose.await(5, TimeUnit.SECONDS)) { "UI dispose release timed out" }
        blockUiDispose = false
    }

    fun resetServiceCloseBarrier() {
        serviceCloseStarted = CountDownLatch(1)
        releaseServiceClose = CountDownLatch(1)
        blockServiceClose = true
    }

    fun awaitServiceClose(): Boolean = serviceCloseStarted.await(5, TimeUnit.SECONDS)

    fun releaseServiceClose() = releaseServiceClose.countDown()

    fun blockServiceCloseIfRequested() {
        if (!blockServiceClose) return
        serviceCloseStarted.countDown()
        check(releaseServiceClose.await(5, TimeUnit.SECONDS)) { "service close release timed out" }
        blockServiceClose = false
    }
}

interface ProviderUi {
    @Composable
    fun Content()
}

class ProviderUiImpl(@Suppress("UNUSED_PARAMETER") context: PluginContext) : ProviderUi {
    @Composable
    override fun Content() {
        RuntimeEvents.events += "provider-content"
        DisposableEffect(Unit) {
            onDispose { RuntimeEvents.events += "provider-dispose" }
        }
    }
}

data class BackendInput(val cpu: Int)

class BackendUiFactory(
    private val constructorContext: PluginContext,
) : com.ghostlock.plugin.ui.v2.BackendUiFactory {
    override fun create(context: BackendUiContext): BackendUiSession {
        check(context.plugin === constructorContext) { "Backend UI context did not preserve PluginContext identity" }
        check(context.extension.extensionId == "backend")
        if (RuntimeEvents.failSessionCreate) {
            context.plugin.services.service(ServiceKey(ScopedService::class.java))
            error("session create failure")
        }
        RuntimeEvents.events += "backend-create:${context.plugin.module.id}"
        RuntimeEvents.events += "backend-context:${System.identityHashCode(context.configurations)}:" +
            "${System.identityHashCode(context.artifacts)}:${System.identityHashCode(context.navigation)}"
        RuntimeEvents.events += "backend-preparations:${context.preparations.entries().joinToString { it.extension.extensionId }}"
        return BackendSession(context)
    }

    private class BackendSession(
        private val context: BackendUiContext,
    ) : BackendUiSession {
        @Composable
        override fun Content() {
            if (RuntimeEvents.failContent) error("content failure")
            val service = context.plugin.services.service(ServiceKey(ScopedService::class.java))
            check(service === context.plugin.services.service(ServiceKey(ScopedService::class.java))) {
                "UI session scope did not preserve service identity"
            }
            RuntimeEvents.events += "backend-content:${service.identity()}"
            context.plugin.extensions.extensions(
                ExtensionPointName("dev.ghostlock.h2fixture.providerUi", ProviderUi::class.java),
            ).forEach { it.Content() }
            DisposableEffect(service) {
                onDispose {
                    RuntimeEvents.blockUiDisposeIfRequested()
                    RuntimeEvents.events += "backend-dispose:${service.identity()}"
                }
            }
        }

        override suspend fun buildRunDraft(): BackendRunDraft {
            RuntimeEvents.cancelDraftIfRequested()
            RuntimeEvents.blockDraftIfRequested()
            if (RuntimeEvents.failDraft) error("draft failure")
            RuntimeEvents.events += "backend-draft"
            return BackendRunDraft(
                typedInput = AttackRequest(7, 3, null),
                configurations = emptyList(),
                artifacts = emptyList(),
                executionDomain = ExecutionDomain.HOST,
            )
        }

        override fun close() {
            RuntimeEvents.events += "backend-session-close"
            RuntimeEvents.blockUiSessionCloseIfRequested()
            if (RuntimeEvents.failUiSessionClose) error("backend session close failure")
        }
    }
}

class BackendUiFactoryWrongConstructor : com.ghostlock.plugin.ui.v2.BackendUiFactory {
    override fun create(context: BackendUiContext): BackendUiSession = error("wrong constructor must be rejected")
}

class CustomUiFactory(
    private val constructorContext: PluginContext,
) : com.ghostlock.plugin.ui.v2.CustomUiFactory {
    override fun create(context: PluginUiContext): CustomUiSession {
        check(context.plugin === constructorContext) { "Custom UI context did not preserve PluginContext identity" }
        check(context.extension.extensionId == "custom")
        RuntimeEvents.events += "custom-create:${context.plugin.module.id}"
        return CustomSession(context)
    }

    private class CustomSession(
        private val context: PluginUiContext,
    ) : CustomUiSession {
        @Composable
        override fun Content() {
            val service = context.plugin.services.service(ServiceKey(ScopedService::class.java))
            RuntimeEvents.events += "custom-content:${service.identity()}"
            DisposableEffect(service) {
                onDispose { RuntimeEvents.events += "custom-dispose:${service.identity()}" }
            }
        }

        override suspend fun buildRunDraft(): CustomRunDraft = CustomRunDraft(
            script = ArtifactRef("script-1", "script", "00".repeat(32)),
            surfaces = SurfaceSelection.AllCompatible,
            configurations = emptyList(),
            artifacts = emptyList(),
            executionDomain = ExecutionDomain.HOST,
        )

        override fun close() {
            RuntimeEvents.events += "custom-session-close"
        }
    }
}

class CustomUiFactoryWrongConstructor : com.ghostlock.plugin.ui.v2.CustomUiFactory {
    override fun create(context: PluginUiContext): CustomUiSession = error("wrong constructor must be rejected")
}

class CustomRuntime

class ConsumerA(@Suppress("UNUSED_PARAMETER") context: PluginContext) : OwnerPoint, AutoCloseable {
    override fun source(): String = "a"

    override fun close() {
        RuntimeEvents.events += "extension-a"
        if (RuntimeEvents.failExtensionClose) error("extension close failure")
    }
}

class ConsumerB(@Suppress("UNUSED_PARAMETER") context: PluginContext) : OwnerPoint, AutoCloseable {
    override fun source(): String = "b"

    override fun close() {
        RuntimeEvents.events += "extension-b"
    }
}

class ScopedServiceImpl(@Suppress("UNUSED_PARAMETER") context: PluginContext) : ScopedService, AutoCloseable {
    init {
        RuntimeEvents.blockIfRequested()
    }
    private val id = RuntimeEvents.nextIdentity.incrementAndGet()

    override fun identity(): Int = id

    override fun close() {
        RuntimeEvents.blockServiceCloseIfRequested()
        RuntimeEvents.events += "service-$id"
        if (RuntimeEvents.failServiceClose) error("service close failure")
    }
}

class HostScopedServiceImpl(context: PluginContext) : HostScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

class PluginScopedServiceImpl(context: PluginContext) : PluginScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

class PreparationScopedServiceImpl(context: PluginContext) : PreparationScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

class RunScopedServiceImpl(context: PluginContext) : RunScopedService, AutoCloseable {
    private val delegate = ScopedServiceImpl(context)
    override fun identity(): Int = delegate.identity()
    override fun close() = delegate.close()
}

@Serializable
data class AttackInputs(
    val profile: ConfigurationRef<Profile>,
    val kernel: ArtifactRef,
)

@Serializable
data class AttackRequest(
    val cpu: Int,
    val attempts: Int,
    val inputs: AttackInputs?,
)

@Serializable
data class AttackResult(val changed: Boolean)

interface AttackOperations {
    suspend fun attack(request: AttackRequest): OperationOutcome<AttackResult>
}

class AttackService(context: PluginContext) :
    AttackOperations,
    RunSessionStopHandler,
    AutoCloseable {
    @Volatile
    private var continuation: CancellableContinuation<OperationOutcome<AttackResult>>? = null
    @Volatile
    private var activeCpu: Int? = null
    private val nativePath = context.paths.nativeLibrary("fixture").also { path ->
        require(java.nio.file.Files.isRegularFile(path))
    }

    override suspend fun attack(request: AttackRequest): OperationOutcome<AttackResult> {
        activeCpu = request.cpu
        if (request.cpu == 97 || request.cpu == 99) {
            return suspendCancellableCoroutine { active -> continuation = active }
        }
        return OperationOutcome.Completed(
            AttackResult(request.cpu > 0),
            com.ghostlock.plugin.api.v2.ExternalEffectState.APPLIED,
        )
    }

    override fun requestStop() {
        if (activeCpu == 97) throw ThrowingMessageException()
        continuation?.cancel()
    }

    override fun close() {
        continuation = null
        check(java.nio.file.Files.exists(nativePath))
        if (activeCpu == 96) throw ThrowingMessageException()
    }

    private class ThrowingMessageException : RuntimeException() {
        override val message: String
            get() = error("message getter failure")
    }
}

class OptionalAttackService(@Suppress("UNUSED_PARAMETER") context: PluginContext) : AttackOperations {
    override suspend fun attack(request: AttackRequest): OperationOutcome<AttackResult> =
        OperationOutcome.Completed(AttackResult(false), com.ghostlock.plugin.api.v2.ExternalEffectState.NONE)
}

class BadDispatcher : OperationDispatcher {
    override val descriptor: OperationSurfaceDescriptor
        get() = error("bad dispatcher must be rejected before construction")

    override suspend fun invoke(call: OperationCall): OperationCallResult =
        error("bad dispatcher must not be invoked")
}

class BadRequestEncoder : OperationRequestEncoder {
    override val descriptor: OperationSurfaceDescriptor
        get() = error("bad request encoder must not be used")

    override fun encode(operation: OperationRef, request: Any): EncodedOperationRequest =
        error("bad request encoder must not be used")
}

class AttackRequestEncoder : OperationRequestEncoder {
    override val descriptor: OperationSurfaceDescriptor = AttackDispatcher.DESCRIPTOR

    override fun encode(operation: OperationRef, request: Any): EncodedOperationRequest {
        require(operation == descriptor.operations.single().ref)
        require(request.javaClass == AttackRequest::class.java)
        val typed = request as AttackRequest
        val configurations = typed.inputs?.let { listOf(it.profile) } ?: emptyList()
        val artifacts = typed.inputs?.let { listOf(it.kernel) } ?: emptyList()
        return EncodedOperationRequest(
            operation,
            OperationValue.ObjectValue(
                mapOf(
                    "cpu" to OperationValue.SignedIntegerValue(typed.cpu.toString()),
                    "attempts" to OperationValue.SignedIntegerValue(typed.attempts.toString()),
                    "inputs" to (typed.inputs?.let { inputs ->
                        OperationValue.ObjectValue(
                            mapOf(
                                "profile" to configurationValue(inputs.profile),
                                "kernel" to artifactValue(inputs.kernel),
                            ),
                        )
                    } ?: OperationValue.Null),
                ),
            ),
            configurations,
            artifacts,
        )
    }

    private fun configurationValue(ref: ConfigurationRef<*>) = OperationValue.ObjectValue(
        mapOf(
            "recordId" to OperationValue.StringValue(ref.recordId.value),
            "ownerPluginId" to OperationValue.StringValue(ref.typeId.ownerPluginId),
            "typeLocalId" to OperationValue.StringValue(ref.typeId.localId),
            "payloadDigest" to OperationValue.StringValue(ref.payloadDigest),
        ),
    )

    private fun artifactValue(ref: ArtifactRef) = OperationValue.ObjectValue(
        mapOf(
            "id" to OperationValue.StringValue(ref.id),
            "kind" to OperationValue.StringValue(ref.kind),
            "digest" to OperationValue.StringValue(ref.digest),
        ),
    )
}

class AttackDispatcher(
    private val resources: RunResources,
    private val serviceProvider: () -> AttackOperations,
) : OperationDispatcher {
    override val descriptor = DESCRIPTOR

    override suspend fun invoke(call: OperationCall): OperationCallResult {
        if (call.ref != descriptor.operations.single().ref) {
            return OperationOutcome.Refused("operation.not-declared", "operation is not declared")
        }
        val fields = (call.request as? OperationValue.ObjectValue)?.value
            ?: return OperationOutcome.Refused("operation.request.invalid", "operation request is invalid")
        if (fields.keys != setOf("cpu", "attempts", "inputs")) {
            return OperationOutcome.Refused("operation.request.invalid", "operation request is invalid")
        }
        val cpu = (fields["cpu"] as? OperationValue.SignedIntegerValue)?.canonicalDecimal?.toIntOrNull()
            ?: return OperationOutcome.Refused("operation.request.invalid", "operation request is invalid")
        val inputs = fields["inputs"]
        if (inputs !== OperationValue.Null) {
            val inputFields = (inputs as? OperationValue.ObjectValue)?.value
                ?: return OperationOutcome.Refused("operation.request.invalid", "operation request is invalid")
            val profile = inputFields["profile"]?.toConfigurationRef()
                ?: return OperationOutcome.Refused("operation.request.invalid", "operation request is invalid")
            val kernel = inputFields["kernel"]?.toArtifactRef()
                ?: return OperationOutcome.Refused("operation.request.invalid", "operation request is invalid")
            if (resources.checkConfiguration(
                    profile,
                    PluginTypeId("dev.ghostlock.h2fixture", "main", "dev.ghostlock.h2fixture.Profile"),
                ) != com.ghostlock.plugin.api.v2.FrozenRefStatus.MATCH
            ) {
                return OperationOutcome.Refused("resource.configuration.mismatch", "configuration is not frozen")
            }
            if (resources.checkArtifact(kernel) != com.ghostlock.plugin.api.v2.FrozenRefStatus.MATCH) {
                return OperationOutcome.Refused("resource.artifact.mismatch", "artifact is not frozen")
            }
        }
        return when (val outcome = serviceProvider().attack(AttackRequest(cpu, 1, null))) {
            is OperationOutcome.Completed -> OperationOutcome.Completed(
                OperationValue.ObjectValue(
                    mapOf("changed" to OperationValue.BooleanValue(outcome.value.changed)),
                ),
                outcome.effect,
            )
            is OperationOutcome.Refused -> outcome
            is OperationOutcome.Failed -> outcome
            is OperationOutcome.Cancelled -> outcome
            is OperationOutcome.Unknown -> outcome
        }
    }

    companion object {
        private val SURFACE = OperationSurfaceId("dev.ghostlock.h2fixture", "attack")
        internal val DESCRIPTOR = OperationSurfaceDescriptor(
            id = SURFACE,
            displayNameKey = "surface.attack",
            serviceInterface = "dev.ghostlock.h2fixture.AttackOperations",
            operations = listOf(
                OperationDescriptor(
                    ref = OperationRef(SURFACE, OperationId("run")),
                    displayNameKey = "operation.run",
                    requestType = OperationType.PluginDto(
                        PluginTypeId("dev.ghostlock.h2fixture", "main", "dev.ghostlock.h2fixture.AttackRequest"),
                        nullable = false,
                    ),
                    successValueType = OperationType.PluginDto(
                        PluginTypeId("dev.ghostlock.h2fixture", "main", "dev.ghostlock.h2fixture.AttackResult"),
                        nullable = false,
                    ),
                    domains = setOf(ExecutionDomain.HOST),
                ),
            ),
        )
    }

    private fun OperationValue.toConfigurationRef(): ConfigurationRef<Profile>? {
        val fields = (this as? OperationValue.ObjectValue)?.value ?: return null
        return ConfigurationRef(
            com.ghostlock.plugin.api.v2.ConfigurationRecordId(
                (fields["recordId"] as? OperationValue.StringValue)?.value ?: return null,
            ),
            ConfigurationTypeId(
                (fields["ownerPluginId"] as? OperationValue.StringValue)?.value ?: return null,
                (fields["typeLocalId"] as? OperationValue.StringValue)?.value ?: return null,
            ),
            (fields["payloadDigest"] as? OperationValue.StringValue)?.value ?: return null,
        )
    }

    private fun OperationValue.toArtifactRef(): ArtifactRef? {
        val fields = (this as? OperationValue.ObjectValue)?.value ?: return null
        return ArtifactRef(
            (fields["id"] as? OperationValue.StringValue)?.value ?: return null,
            (fields["kind"] as? OperationValue.StringValue)?.value ?: return null,
            (fields["digest"] as? OperationValue.StringValue)?.value ?: return null,
        )
    }
}

@Serializable
data class Settings(val attempts: Int)

class SettingsComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<Settings>,
    AutoCloseable {
    private val mutable = MutableStateFlow(Settings(3))
    override val state: StateFlow<Settings> = mutable

    override fun getState(): Settings = mutable.value

    override fun validate(state: Settings): List<StateIssue> =
        if (state.attempts > 0) emptyList() else listOf(StateIssue("attempts.invalid", "attempts must be positive"))

    override fun loadState(state: Settings) {
        mutable.value = state
    }

    fun update(attempts: Int) {
        mutable.value = Settings(attempts)
    }

    override fun close() {
        RuntimeEvents.events += "state"
    }
}

class InvalidDefaultComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<Settings>, AutoCloseable {
    private val mutable = MutableStateFlow(Settings(0))
    override val state: StateFlow<Settings> = mutable
    override fun getState(): Settings = mutable.value
    override fun validate(state: Settings): List<StateIssue> =
        if (state.attempts > 0) emptyList() else listOf(StateIssue("attempts.invalid", "attempts must be positive"))
    override fun loadState(state: Settings) {
        mutable.value = state
    }
    override fun close() {
        RuntimeEvents.events += "state-invalid-default"
    }
}

data class PlainState(val value: Int)

class MissingSerializerComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<PlainState> {
    private val mutable = MutableStateFlow(PlainState(1))
    override val state: StateFlow<PlainState> = mutable
    override fun getState(): PlainState = mutable.value
    override fun validate(state: PlainState): List<StateIssue> = emptyList()
    override fun loadState(state: PlainState) {
        mutable.value = state
    }
}

class ThrowingLoadComponent(@Suppress("UNUSED_PARAMETER") context: PluginContext) :
    PluginStateComponent<Settings>, AutoCloseable {
    private val mutable = MutableStateFlow(Settings(5))
    override val state: StateFlow<Settings> = mutable
    override fun getState(): Settings = mutable.value
    override fun validate(state: Settings): List<StateIssue> = emptyList()
    override fun loadState(state: Settings) {
        error("load failure")
    }
    override fun close() {
        RuntimeEvents.events += "state-throwing-load"
    }
}

class ThrowingExtension(@Suppress("UNUSED_PARAMETER") context: PluginContext) : OwnerPoint {
    init {
        RuntimeEvents.events += "throwing-extension-constructor"
        error("extension constructor failure")
    }
    override fun source(): String = error("unreachable")
}

class IsolatedClass
