package com.ghostlock.plugin.ui.v2

import com.ghostlock.plugin.api.v2.*
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.Collections

class PluginUiException(
    val code: PluginFailureCode,
    val technicalDetail: String,
) : RuntimeException(technicalDetail) {
    init {
        UiValidation.technicalDetail(technicalDetail)
    }
}

enum class UiReadiness {
    READY,
    BUSY,
    NOT_READY,
    FAILED,
}

data class UiStatus(
    val revision: Long,
    val state: UiReadiness,
    val message: PluginMessageRef?,
) {
    init {
        UiValidation.nonnegative(revision, "revision")
    }
}

data class VersionedUiValue(
    val version: Long,
    val value: PluginValue,
) {
    init {
        UiValidation.nonnegative(version, "version")
    }
}

data class BackendUiContext(
    val identity: PluginSessionIdentity,
    val strings: PluginStrings,
    val status: UiStatusSink,
    val state: PluginUiStateStore,
    val preparation: PreparationController,
    val providers: BackendProviderUiDirectory,
    val objects: UserArtifactExchange,
) {
    init {
        require(identity.component().kind() == PluginComponentKind.BACKEND) {
            "backend UI identity must identify a BACKEND component"
        }
    }
}

data class BackendProviderUiContext(
    val identity: PluginSessionIdentity,
    val parent: StableComponentRef,
    val slotId: String,
    val contractId: String,
    val contractVersion: ContractVersion,
    val strings: PluginStrings,
    val status: UiStatusSink,
    val state: PluginUiStateStore,
    val preparation: PreparationController,
    val tools: ToolUiDirectory,
    val objects: UserArtifactExchange,
) {
    init {
        require(identity.component().kind() == PluginComponentKind.BACKEND_PROVIDER) {
            "provider UI identity must identify a BACKEND_PROVIDER component"
        }
        UiValidation.stableCode(slotId, "slotId")
        UiValidation.stableCode(contractId, "contractId")
    }
}

data class ToolUiContext(
    val identity: PluginSessionIdentity,
    val declaredInputs: PreparationInputDescriptors,
    val strings: PluginStrings,
    val status: UiStatusSink,
    val state: PluginUiStateStore,
    val preparation: PreparationController,
    val objects: UserArtifactExchange,
) {
    init {
        require(identity.component().kind() == PluginComponentKind.TOOL) {
            "tool UI identity must identify a TOOL component"
        }
    }
}

data class CustomExecutorUiContext(
    val identity: PluginSessionIdentity,
    val strings: PluginStrings,
    val status: UiStatusSink,
    val state: PluginUiStateStore,
    val scripts: ScriptArtifactStore,
    val objects: UserArtifactExchange,
    val webUi: WebUiPlatformHost?,
    val runtime: CustomRuntimeGateway,
) {
    init {
        require(identity.component().kind() == PluginComponentKind.CUSTOM_EXECUTOR) {
            "custom UI identity must identify a CUSTOM_EXECUTOR component"
        }
    }
}

data class ProviderUiDescriptor(
    val provider: ExactComponentRef,
    val parent: StableComponentRef,
    val slotId: String,
    val contractId: String,
    val contractVersion: ContractVersion,
    val interactive: Boolean,
) {
    init {
        require(provider.kind() == PluginComponentKind.BACKEND_PROVIDER) {
            "provider must identify a BACKEND_PROVIDER component"
        }
        UiValidation.stableCode(slotId, "slotId")
        UiValidation.stableCode(contractId, "contractId")
    }
}

class ToolUiDescriptor(
    tool: ExactComponentRef,
    interactive: Boolean,
    jobIds: List<String>,
) {
    val tool: ExactComponentRef = tool
    val interactive: Boolean = interactive
    val jobIds: List<String> = UiValidation.stableCodes(jobIds, "jobIds")

    init {
        require(tool.kind() == PluginComponentKind.TOOL) {
            "tool must identify a TOOL component"
        }
    }

    operator fun component1() = tool
    operator fun component2() = interactive
    operator fun component3() = jobIds
    fun copy(
        tool: ExactComponentRef = this.tool,
        interactive: Boolean = this.interactive,
        jobIds: List<String> = this.jobIds,
    ) = ToolUiDescriptor(tool, interactive, jobIds)
    override fun equals(other: Any?): Boolean = other is ToolUiDescriptor &&
        tool == other.tool && interactive == other.interactive && jobIds == other.jobIds
    override fun hashCode(): Int = 31 * (31 * tool.hashCode() + interactive.hashCode()) + jobIds.hashCode()
    override fun toString(): String =
        "ToolUiDescriptor(tool=$tool, interactive=$interactive, jobIds=$jobIds)"
}

class BackendUiSnapshot(
    backend: ExactComponentRef,
    catalogGeneration: Long,
    revision: Long,
    executionConfiguration: PluginDocumentHandle,
    providers: Map<String, ExactProviderBinding>,
) {
    val backend: ExactComponentRef = backend
    val catalogGeneration: Long = catalogGeneration
    val revision: Long = revision
    val executionConfiguration: PluginDocumentHandle = executionConfiguration
    val providers: Map<String, ExactProviderBinding> = UiValidation.map(providers, "providers")

    init {
        require(backend.kind() == PluginComponentKind.BACKEND) {
            "backend must identify a BACKEND component"
        }
        UiValidation.nonnegative(catalogGeneration, "catalogGeneration")
        UiValidation.nonnegative(revision, "revision")
        UiValidation.stableCodeKeys(this.providers, "providers")
        require(this.providers.values.all { it.catalogGeneration() == catalogGeneration }) {
            "provider catalog generation mismatch"
        }
    }

    operator fun component1() = backend
    operator fun component2() = catalogGeneration
    operator fun component3() = revision
    operator fun component4() = executionConfiguration
    operator fun component5() = providers
    fun copy(
        backend: ExactComponentRef = this.backend,
        catalogGeneration: Long = this.catalogGeneration,
        revision: Long = this.revision,
        executionConfiguration: PluginDocumentHandle = this.executionConfiguration,
        providers: Map<String, ExactProviderBinding> = this.providers,
    ) = BackendUiSnapshot(backend, catalogGeneration, revision, executionConfiguration, providers)
    override fun equals(other: Any?): Boolean = other is BackendUiSnapshot &&
        backend == other.backend && catalogGeneration == other.catalogGeneration &&
        revision == other.revision && executionConfiguration == other.executionConfiguration &&
        providers == other.providers
    override fun hashCode(): Int {
        var result = backend.hashCode()
        result = 31 * result + catalogGeneration.hashCode()
        result = 31 * result + revision.hashCode()
        result = 31 * result + executionConfiguration.hashCode()
        return 31 * result + providers.hashCode()
    }
    override fun toString(): String =
        "BackendUiSnapshot(backend=$backend, catalogGeneration=$catalogGeneration, " +
            "revision=$revision, executionConfiguration=$executionConfiguration, providers=$providers)"
}

data class ProviderUiSnapshot(
    val provider: ExactComponentRef,
    val parent: StableComponentRef,
    val slotId: String,
    val contractId: String,
    val contractVersion: ContractVersion,
    val catalogGeneration: Long,
    val revision: Long,
    val physicalOutputs: PublishedOutputSet,
) {
    init {
        require(provider.kind() == PluginComponentKind.BACKEND_PROVIDER) {
            "provider must identify a BACKEND_PROVIDER component"
        }
        UiValidation.stableCode(slotId, "slotId")
        UiValidation.stableCode(contractId, "contractId")
        UiValidation.nonnegative(catalogGeneration, "catalogGeneration")
        UiValidation.nonnegative(revision, "revision")
    }
}

data class ToolUiSnapshot(
    val tool: ExactComponentRef,
    val catalogGeneration: Long,
    val revision: Long,
    val outputs: PublishedOutputSet,
) {
    init {
        require(tool.kind() == PluginComponentKind.TOOL) {
            "tool must identify a TOOL component"
        }
        UiValidation.nonnegative(catalogGeneration, "catalogGeneration")
        UiValidation.nonnegative(revision, "revision")
    }
}

class PreparationRequest(
    job: ResolvedPreparationJob,
    selectionSlotId: String,
    inputRevision: Long,
    inputs: PreparationInputHandles,
    parameterDocuments: Map<String, PluginDocumentHandle>,
) {
    val job: ResolvedPreparationJob = job
    val selectionSlotId: String = selectionSlotId
    val inputRevision: Long = inputRevision
    val inputs: PreparationInputHandles = inputs
    val parameterDocuments: Map<String, PluginDocumentHandle> =
        UiValidation.map(parameterDocuments, "parameterDocuments")

    init {
        UiValidation.stableCode(selectionSlotId, "selectionSlotId")
        UiValidation.nonnegative(inputRevision, "inputRevision")
        UiValidation.stableCodeKeys(this.parameterDocuments, "parameterDocuments")
    }

    operator fun component1() = job
    operator fun component2() = selectionSlotId
    operator fun component3() = inputRevision
    operator fun component4() = inputs
    operator fun component5() = parameterDocuments
    fun copy(
        job: ResolvedPreparationJob = this.job,
        selectionSlotId: String = this.selectionSlotId,
        inputRevision: Long = this.inputRevision,
        inputs: PreparationInputHandles = this.inputs,
        parameterDocuments: Map<String, PluginDocumentHandle> = this.parameterDocuments,
    ) = PreparationRequest(job, selectionSlotId, inputRevision, inputs, parameterDocuments)
    override fun equals(other: Any?): Boolean = other is PreparationRequest &&
        job == other.job && selectionSlotId == other.selectionSlotId &&
        inputRevision == other.inputRevision && inputs == other.inputs &&
        parameterDocuments == other.parameterDocuments
    override fun hashCode(): Int {
        var result = job.hashCode()
        result = 31 * result + selectionSlotId.hashCode()
        result = 31 * result + inputRevision.hashCode()
        result = 31 * result + inputs.hashCode()
        return 31 * result + parameterDocuments.hashCode()
    }
    override fun toString(): String =
        "PreparationRequest(job=$job, selectionSlotId=$selectionSlotId, " +
            "inputRevision=$inputRevision, inputs=$inputs, parameterDocuments=$parameterDocuments)"
}

class PreparationInputDescriptors(
    documents: Map<String, PluginDocumentDescriptor>,
    artifacts: Map<String, PluginArtifactDescriptor>,
) {
    val documents: Map<String, PluginDocumentDescriptor> = UiValidation.map(documents, "documents")
    val artifacts: Map<String, PluginArtifactDescriptor> = UiValidation.map(artifacts, "artifacts")

    init {
        UiValidation.stableCodeKeys(this.documents, "documents")
        UiValidation.stableCodeKeys(this.artifacts, "artifacts")
        UiValidation.disjoint(this.documents.keys, this.artifacts.keys, "preparation inputs")
    }

    operator fun component1() = documents
    operator fun component2() = artifacts
    fun copy(
        documents: Map<String, PluginDocumentDescriptor> = this.documents,
        artifacts: Map<String, PluginArtifactDescriptor> = this.artifacts,
    ) = PreparationInputDescriptors(documents, artifacts)
    override fun equals(other: Any?): Boolean = other is PreparationInputDescriptors &&
        documents == other.documents && artifacts == other.artifacts
    override fun hashCode(): Int = 31 * documents.hashCode() + artifacts.hashCode()
    override fun toString(): String =
        "PreparationInputDescriptors(documents=$documents, artifacts=$artifacts)"
}

class PreparationInputHandles(
    documents: Map<String, PluginDocumentHandle>,
    artifacts: Map<String, PluginArtifactHandle>,
) {
    val documents: Map<String, PluginDocumentHandle> = UiValidation.map(documents, "documents")
    val artifacts: Map<String, PluginArtifactHandle> = UiValidation.map(artifacts, "artifacts")

    init {
        UiValidation.stableCodeKeys(this.documents, "documents")
        UiValidation.stableCodeKeys(this.artifacts, "artifacts")
        UiValidation.disjoint(this.documents.keys, this.artifacts.keys, "preparation inputs")
    }

    operator fun component1() = documents
    operator fun component2() = artifacts
    fun copy(
        documents: Map<String, PluginDocumentHandle> = this.documents,
        artifacts: Map<String, PluginArtifactHandle> = this.artifacts,
    ) = PreparationInputHandles(documents, artifacts)
    override fun equals(other: Any?): Boolean = other is PreparationInputHandles &&
        documents == other.documents && artifacts == other.artifacts
    override fun hashCode(): Int = 31 * documents.hashCode() + artifacts.hashCode()
    override fun toString(): String =
        "PreparationInputHandles(documents=$documents, artifacts=$artifacts)"
}

enum class ObjectSelectionState {
    RESTORED,
    NONE,
    STALE,
    MISSING,
    CANCELLED,
}

class PreparationRestoreRequest(
    component: ExactComponentRef,
    jobId: String,
    selectionSlotId: String,
    expectedInputDigests: Map<String, Sha256>,
    expectedParameterDigests: Map<String, Sha256>,
) {
    val component: ExactComponentRef = component
    val jobId: String = jobId
    val selectionSlotId: String = selectionSlotId
    val expectedInputDigests: Map<String, Sha256> =
        UiValidation.map(expectedInputDigests, "expectedInputDigests")
    val expectedParameterDigests: Map<String, Sha256> =
        UiValidation.map(expectedParameterDigests, "expectedParameterDigests")

    init {
        UiValidation.stableCode(jobId, "jobId")
        UiValidation.stableCode(selectionSlotId, "selectionSlotId")
        UiValidation.stableCodeKeys(this.expectedInputDigests, "expectedInputDigests")
        UiValidation.stableCodeKeys(this.expectedParameterDigests, "expectedParameterDigests")
    }

    operator fun component1() = component
    operator fun component2() = jobId
    operator fun component3() = selectionSlotId
    operator fun component4() = expectedInputDigests
    operator fun component5() = expectedParameterDigests
    fun copy(
        component: ExactComponentRef = this.component,
        jobId: String = this.jobId,
        selectionSlotId: String = this.selectionSlotId,
        expectedInputDigests: Map<String, Sha256> = this.expectedInputDigests,
        expectedParameterDigests: Map<String, Sha256> = this.expectedParameterDigests,
    ) = PreparationRestoreRequest(
        component,
        jobId,
        selectionSlotId,
        expectedInputDigests,
        expectedParameterDigests,
    )
    override fun equals(other: Any?): Boolean = other is PreparationRestoreRequest &&
        component == other.component && jobId == other.jobId &&
        selectionSlotId == other.selectionSlotId &&
        expectedInputDigests == other.expectedInputDigests &&
        expectedParameterDigests == other.expectedParameterDigests
    override fun hashCode(): Int {
        var result = component.hashCode()
        result = 31 * result + jobId.hashCode()
        result = 31 * result + selectionSlotId.hashCode()
        result = 31 * result + expectedInputDigests.hashCode()
        return 31 * result + expectedParameterDigests.hashCode()
    }
    override fun toString(): String =
        "PreparationRestoreRequest(component=$component, jobId=$jobId, " +
            "selectionSlotId=$selectionSlotId, expectedInputDigests=$expectedInputDigests, " +
            "expectedParameterDigests=$expectedParameterDigests)"
}

data class PreparationRestoreResult(
    val state: ObjectSelectionState,
    val outputs: PublishedOutputSet?,
) {
    init {
        require((state == ObjectSelectionState.RESTORED) == (outputs != null)) {
            "outputs must be present exactly for RESTORED"
        }
    }
}

class ArtifactSelectionRequest(
    selectionSlotId: String,
    kindId: String,
    target: TargetVariant?,
    allowedExtensions: List<String>,
) {
    val selectionSlotId: String = selectionSlotId
    val kindId: String = kindId
    val target: TargetVariant? = target
    val allowedExtensions: List<String> = UiValidation.list(allowedExtensions, "allowedExtensions")

    init {
        UiValidation.stableCode(selectionSlotId, "selectionSlotId")
        UiValidation.stableCode(kindId, "kindId")
    }

    operator fun component1() = selectionSlotId
    operator fun component2() = kindId
    operator fun component3() = target
    operator fun component4() = allowedExtensions
    fun copy(
        selectionSlotId: String = this.selectionSlotId,
        kindId: String = this.kindId,
        target: TargetVariant? = this.target,
        allowedExtensions: List<String> = this.allowedExtensions,
    ) = ArtifactSelectionRequest(selectionSlotId, kindId, target, allowedExtensions)
    override fun equals(other: Any?): Boolean = other is ArtifactSelectionRequest &&
        selectionSlotId == other.selectionSlotId && kindId == other.kindId &&
        target == other.target && allowedExtensions == other.allowedExtensions
    override fun hashCode(): Int {
        var result = selectionSlotId.hashCode()
        result = 31 * result + kindId.hashCode()
        result = 31 * result + (target?.hashCode() ?: 0)
        return 31 * result + allowedExtensions.hashCode()
    }
    override fun toString(): String =
        "ArtifactSelectionRequest(selectionSlotId=$selectionSlotId, kindId=$kindId, " +
            "target=$target, allowedExtensions=$allowedExtensions)"
}

data class ArtifactSelectionResult(
    val state: ObjectSelectionState,
    val artifact: PluginArtifactHandle?,
) {
    init {
        require((state == ObjectSelectionState.RESTORED) == (artifact != null)) {
            "artifact must be present exactly for RESTORED"
        }
    }
}

data class WebUiResponse(
    val requestId: Long,
    val completion: CapabilityCompletion,
    val payload: PluginValue,
    val reasonCode: String,
) {
    init {
        require(requestId > 0) { "requestId must be positive" }
        UiValidation.stableCode(reasonCode, "reasonCode")
    }
}

private object UiValidation {
    private val stableCode = Regex("[A-Za-z0-9][A-Za-z0-9._:/-]*")

    fun stableCode(value: String, name: String): String {
        require(value.isNotEmpty() && stableCode.matches(value)) { "$name is not a stable code" }
        require(Normalizer.isNormalized(value, Normalizer.Form.NFC)) { "$name must be NFC" }
        requireValidUnicode(value, name)
        return value
    }

    fun nonnegative(value: Long, name: String): Long {
        require(value >= 0) { "$name must be nonnegative" }
        return value
    }

    fun <T> list(value: List<T>, name: String): List<T> {
        val snapshot = ArrayList(value)
        require(snapshot.none { it == null }) { "$name contains null" }
        return Collections.unmodifiableList(snapshot)
    }

    fun <K, V> map(value: Map<K, V>, name: String): Map<K, V> {
        val snapshot = LinkedHashMap(value)
        require(snapshot.entries.none { it.key == null || it.value == null }) { "$name contains null" }
        return Collections.unmodifiableMap(snapshot)
    }

    fun stableCodes(value: List<String>, name: String): List<String> {
        val snapshot = list(value, name)
        snapshot.forEach { stableCode(it, name) }
        require(snapshot.toSet().size == snapshot.size) { "$name contains duplicate values" }
        return snapshot
    }

    fun stableCodeKeys(value: Map<String, *>, name: String) {
        value.keys.forEach { stableCode(it, "$name key") }
    }

    fun disjoint(left: Set<String>, right: Set<String>, name: String) {
        require(left.none(right::contains)) { "$name contains an id in both maps" }
    }

    fun technicalDetail(value: String): String {
        requireValidUnicode(value, "technicalDetail")
        require(value.codePoints().noneMatch { Character.isISOControl(it) ||
            Character.getType(it) == Character.LINE_SEPARATOR.toInt() ||
            Character.getType(it) == Character.PARAGRAPH_SEPARATOR.toInt() }) {
            "technicalDetail must be single-line printable text"
        }
        require(value.toByteArray(StandardCharsets.UTF_8).size <= 4096) {
            "technicalDetail exceeds 4096 UTF-8 bytes"
        }
        return value
    }

    private fun requireValidUnicode(value: String, name: String) {
        var offset = 0
        while (offset < value.length) {
            val unit = value[offset]
            require(!Character.isSurrogate(unit) ||
                Character.isHighSurrogate(unit) && offset + 1 < value.length &&
                Character.isLowSurrogate(value[offset + 1])) {
                "$name contains an unpaired surrogate"
            }
            offset += Character.charCount(value.codePointAt(offset))
        }
    }
}
