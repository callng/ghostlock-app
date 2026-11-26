package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.api.v2.ContractVersion
import com.ghostlock.plugin.api.v2.ExactComponentRef
import com.ghostlock.plugin.api.v2.PluginDocumentDescriptor
import com.ghostlock.plugin.api.v2.PluginDocumentHandle
import com.ghostlock.plugin.api.v2.PluginException
import com.ghostlock.plugin.api.v2.PluginFailureCode
import com.ghostlock.plugin.api.v2.PluginProvenance
import com.ghostlock.plugin.api.v2.ProvenanceKind
import com.ghostlock.plugin.api.v2.PublishedOutputSet
import com.ghostlock.plugin.api.v2.Sha256
import com.ghostlock.plugin.api.v2.StableComponentRef
import com.ghostlock.plugin.ui.v2.ObjectSelectionState
import com.ghostlock.plugin.ui.v2.PreparationRestoreRequest
import com.ghostlock.plugin.ui.v2.PreparationRestoreResult
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.Optional
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class FixtureCallerContext(val owner: StableComponentRef)

class FixtureDocumentHandle internal constructor(
    val leaseId: Long,
    private val storedDescriptor: PluginDocumentDescriptor,
    bytes: ByteArray,
) : PluginDocumentHandle {
    private val content = bytes.copyOf()
    private val active = AtomicBoolean(true)

    val isActive: Boolean get() = active.get()

    override fun descriptor(): PluginDocumentDescriptor = storedDescriptor

    override fun openStream(): InputStream {
        if (!active.get()) throw PluginException(PluginFailureCode.NOT_READY, "fixture handle lease expired")
        return ByteArrayInputStream(content)
    }

    internal fun expire() {
        active.set(false)
    }
}

enum class FixturePublicationState { OPEN, PUBLISHED, CANCELLED, FAILED }

class PublicationBatchFixture internal constructor(
    private val store: RebindFixtureStore,
    private val caller: FixtureCallerContext,
    private val component: ExactComponentRef,
    private val jobId: String,
    private val selectionSlotId: String,
    private val inputDigests: Map<String, Sha256>,
    private val parameterDigests: Map<String, Sha256>,
    declaredOutputIds: Set<String>,
) : AutoCloseable {
    private val declaredOutputs = LinkedHashSet(declaredOutputIds)
    private val staged = LinkedHashMap<String, ByteArray>()

    var state: FixturePublicationState = FixturePublicationState.OPEN
        private set

    init {
        require(declaredOutputs.isNotEmpty()) { "declaredOutputIds must not be empty" }
        require(declaredOutputs.none(String::isBlank)) { "declaredOutputIds contains a blank id" }
    }

    @Synchronized
    fun stageDocument(outputId: String, bytes: ByteArray) {
        requireOpen()
        require(outputId in declaredOutputs) { "outputId was not declared: $outputId" }
        require(outputId !in staged) { "outputId was already staged: $outputId" }
        staged[outputId] = bytes.copyOf()
    }

    @Synchronized
    fun publish(simulateCommitFailure: Boolean = false): UUID {
        requireOpen()
        if (staged.keys != declaredOutputs) {
            state = FixturePublicationState.FAILED
            staged.clear()
            throw PluginException(PluginFailureCode.CONTRACT_FAILURE, "not every declared output completed")
        }
        return try {
            store.commitPublication(
                caller,
                component,
                jobId,
                selectionSlotId,
                inputDigests,
                parameterDigests,
                staged,
                simulateCommitFailure,
            ).also {
                state = FixturePublicationState.PUBLISHED
                staged.clear()
            }
        } catch (error: PluginException) {
            state = FixturePublicationState.FAILED
            staged.clear()
            throw error
        }
    }

    @Synchronized
    fun cancel() {
        if (state == FixturePublicationState.CANCELLED) return
        if (state != FixturePublicationState.OPEN) {
            throw PluginException(PluginFailureCode.CONTRACT_FAILURE, "publication batch is already terminal")
        }
        staged.clear()
        state = FixturePublicationState.CANCELLED
    }

    @Synchronized
    override fun close() {
        if (state == FixturePublicationState.OPEN) cancel()
    }

    private fun requireOpen() {
        if (state != FixturePublicationState.OPEN) {
            throw PluginException(PluginFailureCode.CONTRACT_FAILURE, "publication batch is not open")
        }
    }
}

enum class FixtureCutoffRebindState { BOUND, FAILED }

class FixtureCutoffRebindResult internal constructor(
    val state: FixtureCutoffRebindState,
    handles: List<FixtureDocumentHandle>,
    rolledBackHandles: List<FixtureDocumentHandle>,
) : AutoCloseable {
    val handles: List<FixtureDocumentHandle> = Collections.unmodifiableList(ArrayList(handles))
    val rolledBackHandles: List<FixtureDocumentHandle> = Collections.unmodifiableList(ArrayList(rolledBackHandles))

    override fun close() {
        handles.forEach(FixtureDocumentHandle::expire)
    }
}

/** Contract-only fixture. It is not a persistent store, GC implementation, or production Host service. */
class RebindFixtureStore {
    private val records = LinkedHashMap<UUID, StoredRecord>()
    private val selections = LinkedHashMap<SelectionKey, UUID>()
    private val additionalRoots = LinkedHashMap<UUID, Int>()
    private val nextLeaseId = AtomicLong(1)

    fun beginPublication(
        caller: FixtureCallerContext,
        component: ExactComponentRef,
        jobId: String,
        selectionSlotId: String,
        inputDigests: Map<String, Sha256>,
        parameterDigests: Map<String, Sha256>,
        declaredOutputIds: Set<String>,
    ): PublicationBatchFixture = PublicationBatchFixture(
        this,
        caller,
        component,
        jobId,
        selectionSlotId,
        LinkedHashMap(inputDigests),
        LinkedHashMap(parameterDigests),
        declaredOutputIds,
    )

    fun publishSelected(
        caller: FixtureCallerContext,
        component: ExactComponentRef,
        jobId: String,
        selectionSlotId: String,
        inputDigests: Map<String, Sha256>,
        parameterDigests: Map<String, Sha256>,
        documents: Map<String, ByteArray>,
    ): UUID {
        val batch = beginPublication(
            caller, component, jobId, selectionSlotId, inputDigests, parameterDigests, documents.keys,
        )
        documents.forEach(batch::stageDocument)
        return batch.publish()
    }

    @Synchronized
    internal fun commitPublication(
        caller: FixtureCallerContext,
        component: ExactComponentRef,
        jobId: String,
        selectionSlotId: String,
        inputDigests: Map<String, Sha256>,
        parameterDigests: Map<String, Sha256>,
        documents: Map<String, ByteArray>,
        simulateCommitFailure: Boolean,
    ): UUID {
        val recordId = UUID.randomUUID()
        records[recordId] = StoredRecord(
            recordId,
            component,
            jobId,
            selectionSlotId,
            LinkedHashMap(inputDigests),
            LinkedHashMap(parameterDigests),
            documents.mapValuesTo(LinkedHashMap()) { it.value.copyOf() },
        )
        if (simulateCommitFailure) {
            records.remove(recordId)
            throw PluginException(PluginFailureCode.IO_FAILURE, "simulated partial commit rolled back")
        }
        selections[selectionKey(caller, component, jobId, selectionSlotId)] = recordId
        return recordId
    }

    @Synchronized
    fun restore(caller: FixtureCallerContext, request: PreparationRestoreRequest): PreparationRestoreResult {
        val key = selectionKey(caller, request.component, request.jobId, request.selectionSlotId)
        val recordId = selections[key] ?: return PreparationRestoreResult(ObjectSelectionState.NONE, null)
        val record = records[recordId] ?: run {
            selections.remove(key)
            return PreparationRestoreResult(ObjectSelectionState.MISSING, null)
        }
        if (record.missing) {
            selections.remove(key)
            return PreparationRestoreResult(ObjectSelectionState.MISSING, null)
        }
        if (!record.matches(request)) {
            selections.remove(key)
            return PreparationRestoreResult(ObjectSelectionState.STALE, null)
        }
        return PreparationRestoreResult(ObjectSelectionState.RESTORED, outputSet(record))
    }

    @Synchronized
    fun rebindForCutoff(
        caller: FixtureCallerContext,
        request: PreparationRestoreRequest,
        failAfterAcquisitions: Int? = null,
    ): FixtureCutoffRebindResult {
        require(failAfterAcquisitions == null || failAfterAcquisitions > 0) {
            "failAfterAcquisitions must be positive"
        }
        val key = selectionKey(caller, request.component, request.jobId, request.selectionSlotId)
        val recordId = selections[key]
            ?: throw PluginException(PluginFailureCode.NOT_FOUND, "no selected fixture record")
        val record = records[recordId]
            ?: throw PluginException(PluginFailureCode.NOT_FOUND, "selected fixture record is missing")
        if (record.missing || !record.matches(request)) {
            throw PluginException(PluginFailureCode.IDENTITY_MISMATCH, "selected fixture record is not reusable")
        }
        val acquired = ArrayList<FixtureDocumentHandle>()
        record.documents.forEach { (outputId, bytes) ->
            acquired += documentHandle(record, outputId, bytes)
            if (failAfterAcquisitions == acquired.size) {
                acquired.asReversed().forEach(FixtureDocumentHandle::expire)
                return FixtureCutoffRebindResult(FixtureCutoffRebindState.FAILED, emptyList(), acquired)
            }
        }
        return FixtureCutoffRebindResult(FixtureCutoffRebindState.BOUND, acquired, emptyList())
    }

    @Synchronized
    fun markMissing(recordId: UUID) {
        val record = records[recordId] ?: error("unknown fixture record $recordId")
        record.missing = true
    }

    @Synchronized
    fun clear(
        caller: FixtureCallerContext,
        component: ExactComponentRef,
        jobId: String,
        selectionSlotId: String,
    ): Boolean = selections.remove(selectionKey(caller, component, jobId, selectionSlotId)) != null

    @Synchronized
    fun retainRecord(recordId: UUID) {
        require(recordId in records) { "unknown fixture record $recordId" }
        additionalRoots[recordId] = (additionalRoots[recordId] ?: 0) + 1
    }

    @Synchronized
    fun releaseRecord(recordId: UUID) {
        val count = additionalRoots[recordId] ?: error("fixture record has no additional root: $recordId")
        if (count == 1) additionalRoots.remove(recordId) else additionalRoots[recordId] = count - 1
    }

    @Synchronized
    fun eligibleForCollection(): Set<UUID> {
        val selected = selections.values.toSet()
        return Collections.unmodifiableSet(records.keys.filterTo(LinkedHashSet()) {
            it !in selected && (additionalRoots[it] ?: 0) == 0
        })
    }

    @Synchronized
    fun collectUnrooted(): Set<UUID> {
        val collected = LinkedHashSet(eligibleForCollection())
        collected.forEach(records::remove)
        return Collections.unmodifiableSet(collected)
    }

    @Synchronized
    fun selectedRootCount(): Int = selections.size

    @Synchronized
    fun recordIds(): Set<UUID> = Collections.unmodifiableSet(LinkedHashSet(records.keys))

    private fun outputSet(record: StoredRecord): PublishedOutputSet {
        val handles = LinkedHashMap<String, PluginDocumentHandle>()
        record.documents.forEach { (outputId, bytes) ->
            handles[outputId] = documentHandle(record, outputId, bytes)
        }
        return PublishedOutputSet(handles, emptyMap())
    }

    private fun documentHandle(record: StoredRecord, outputId: String, bytes: ByteArray): FixtureDocumentHandle {
        val provenance = PluginProvenance(
            ProvenanceKind.PREPARED,
            record.component.exactPackage(),
            Optional.empty(),
        )
        return FixtureDocumentHandle(
            nextLeaseId.getAndIncrement(),
            PluginDocumentDescriptor(
                "ghostlock.testkit.document",
                ContractVersion(1, 0),
                "${record.id}:$outputId",
                Sha256(bytes.sha256()),
                provenance,
            ),
            bytes,
        )
    }

    private fun selectionKey(
        caller: FixtureCallerContext,
        component: ExactComponentRef,
        jobId: String,
        selectionSlotId: String,
    ): SelectionKey {
        val target = StableComponentRef(
            component.exactPackage().release().stablePackage(),
            component.componentId(),
        )
        return SelectionKey(caller.owner, target, jobId, selectionSlotId)
    }

    private data class SelectionKey(
        val caller: StableComponentRef,
        val target: StableComponentRef,
        val jobId: String,
        val selectionSlotId: String,
    )

    private class StoredRecord(
        val id: UUID,
        val component: ExactComponentRef,
        val jobId: String,
        val selectionSlotId: String,
        val inputDigests: Map<String, Sha256>,
        val parameterDigests: Map<String, Sha256>,
        val documents: Map<String, ByteArray>,
    ) {
        var missing: Boolean = false

        fun matches(request: PreparationRestoreRequest): Boolean =
            component == request.component &&
                jobId == request.jobId &&
                selectionSlotId == request.selectionSlotId &&
                inputDigests == request.expectedInputDigests &&
                parameterDigests == request.expectedParameterDigests
    }
}

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
