package com.ghostlock.plugin.ui.v2

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.ghostlock.plugin.api.v2.*
import java.io.InputStream
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class UiContractTest {
    @Test
    fun uiApiVersionAndStatusContractsAreExact() {
        assertEquals(2, PluginUiApi.MAJOR)
        assertEquals(0, PluginUiApi.MINOR)
        assertFailsWith<IllegalArgumentException> {
            UiStatus(-1, UiReadiness.NOT_READY, null)
        }
        assertFailsWith<IllegalArgumentException> {
            VersionedUiValue(-1, PluginValue.nullValue())
        }

        val failure = assertFailsWith<IllegalArgumentException> {
            PluginUiException(PluginFailureCode.CONTRACT_FAILURE, "bad\nline")
        }
        assertEquals("technicalDetail must be single-line printable text", failure.message)
    }

    @Test
    fun contextsRejectWrongComponentRoles() {
        val services = FakeServices()
        assertFailsWith<IllegalArgumentException> {
            BackendUiContext(
                session(PluginComponentKind.TOOL), services, services, services,
                services, services, services,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ToolUiContext(
                session(PluginComponentKind.BACKEND),
                PreparationInputDescriptors(emptyMap(), emptyMap()),
                services,
                services,
                services,
                services,
                services,
            )
        }
    }

    @Test
    fun descriptorsAndSnapshotsRejectIdentityDrift() {
        val backend = component(PluginComponentKind.BACKEND)
        val provider = component(PluginComponentKind.BACKEND_PROVIDER)
        val tool = component(PluginComponentKind.TOOL)
        val parent = StableComponentRef(backend.exactPackage().release().stablePackage(), backend.componentId())

        ProviderUiDescriptor(provider, parent, "physical", "profile", ContractVersion(1, 0), true)
        ToolUiDescriptor(tool, false, listOf("extract", "decode"))
        assertFailsWith<IllegalArgumentException> {
            ToolUiDescriptor(tool, false, listOf("extract", "extract"))
        }
        assertFailsWith<IllegalArgumentException> {
            ProviderUiDescriptor(tool, parent, "physical", "profile", ContractVersion(1, 0), true)
        }
        assertFailsWith<IllegalArgumentException> {
            BackendUiSnapshot(
                backend,
                5,
                2,
                documentHandle(),
                mapOf("physical" to ExactProviderBinding(
                    provider,
                    parent,
                    "physical",
                    "profile",
                    ContractVersion(1, 0),
                    4,
                    2,
                    PublishedOutputSet(emptyMap(), emptyMap()),
                )),
            )
        }
    }

    @Test
    fun restoredResultsRequireFreshHandlePayloadsOnlyForRestored() {
        val outputs = PublishedOutputSet(emptyMap(), emptyMap())
        PreparationRestoreResult(ObjectSelectionState.RESTORED, outputs)
        PreparationRestoreResult(ObjectSelectionState.STALE, null)
        assertFailsWith<IllegalArgumentException> {
            PreparationRestoreResult(ObjectSelectionState.RESTORED, null)
        }
        assertFailsWith<IllegalArgumentException> {
            PreparationRestoreResult(ObjectSelectionState.MISSING, outputs)
        }

        val artifact = artifactHandle()
        ArtifactSelectionResult(ObjectSelectionState.RESTORED, artifact)
        ArtifactSelectionResult(ObjectSelectionState.CANCELLED, null)
        assertFailsWith<IllegalArgumentException> {
            ArtifactSelectionResult(ObjectSelectionState.NONE, artifact)
        }
    }

    @Test
    fun preparationInputsUseDisjointStableIds() {
        val document = documentHandle()
        val artifact = artifactHandle()
        PreparationInputHandles(mapOf("profile" to document), mapOf("kernel" to artifact))
        assertFailsWith<IllegalArgumentException> {
            PreparationInputHandles(mapOf("input" to document), mapOf("input" to artifact))
        }
        ArtifactSelectionRequest("ko", "kernel-module", null, emptyList())
    }

    @Test
    fun collectionDtosOwnImmutableOrderedSnapshots() {
        val mutableJobs = mutableListOf("extract", "decode")
        val descriptor = ToolUiDescriptor(component(PluginComponentKind.TOOL), false, mutableJobs)
        mutableJobs.clear()
        assertEquals(listOf("extract", "decode"), descriptor.jobIds)
        assertFailsWith<UnsupportedOperationException> {
            @Suppress("UNCHECKED_CAST")
            (descriptor.jobIds as MutableList<String>).add("serialize")
        }

        val mutableDocuments = linkedMapOf("profile" to documentHandle())
        val inputs = PreparationInputHandles(mutableDocuments, emptyMap())
        mutableDocuments.clear()
        assertEquals(listOf("profile"), inputs.documents.keys.toList())
        assertFailsWith<UnsupportedOperationException> {
            @Suppress("UNCHECKED_CAST")
            (inputs.documents as MutableMap<String, PluginDocumentHandle>).clear()
        }
        assertEquals(inputs, inputs.copy())
    }

    @Test
    fun collectionValidationUsesTheCapturedSnapshotOnly() {
        val safe = documentHandle()
        var iteration = 0
        val changing = object : Map<String, PluginDocumentHandle> {
            override val size: Int = 1
            override fun isEmpty() = false
            override fun containsKey(key: String) = key == "safe"
            override fun containsValue(value: PluginDocumentHandle) = value == safe
            override fun get(key: String) = if (key == "safe") safe else null
            override val keys: Set<String> get() = setOf("safe")
            override val values: Collection<PluginDocumentHandle> get() = listOf(safe)
            override val entries: Set<Map.Entry<String, PluginDocumentHandle>>
                get() {
                    iteration++
                    val key = if (iteration == 2) "invalid key" else "safe"
                    return mapOf(key to safe).entries
                }
        }

        val inputs = PreparationInputHandles(changing, emptyMap())
        assertEquals(listOf("safe"), inputs.documents.keys.toList())
        assertEquals(1, iteration)
    }

    @Test
    fun webUiResponseRequiresPositiveRequestAndStableReason() {
        WebUiResponse(1, CapabilityCompletion.COMPLETED, PluginValue.nullValue(), "ok")
        assertFailsWith<IllegalArgumentException> {
            WebUiResponse(0, CapabilityCompletion.CANCELLED, PluginValue.nullValue(), "cancelled")
        }
        assertFailsWith<IllegalArgumentException> {
            WebUiResponse(1, CapabilityCompletion.FAILED, PluginValue.nullValue(), "bad reason")
        }
    }

    @Test
    fun nestedStatusReadInvalidatesParentCompositionWithoutPolling() = runBlocking {
        val handle = ObservableToolHandle(component(PluginComponentKind.TOOL))
        val frameClock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
                onFrame(System.nanoTime())
        }
        val recomposer = Recomposer(coroutineContext + frameClock)
        val composition = Composition(UnitApplier(), recomposer)
        var observed = UiStatus(0, UiReadiness.NOT_READY, null)
        var compositions = 0
        val runner = launch(frameClock, start = CoroutineStart.UNDISPATCHED) {
            recomposer.runRecomposeAndApplyChanges()
        }
        composition.setContent {
            observed = handle.status()
            compositions++
        }
        recomposer.awaitIdle()
        assertEquals(UiReadiness.NOT_READY, observed.state)

        handle.publish(UiStatus(1, UiReadiness.READY, null))
        Snapshot.sendApplyNotifications()
        recomposer.awaitIdle()
        assertEquals(UiReadiness.READY, observed.state)
        assertTrue(compositions >= 2)

        composition.dispose()
        recomposer.close()
        runner.cancelAndJoin()
    }

    private class UnitApplier : AbstractApplier<Unit>(Unit) {
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
        override fun remove(index: Int, count: Int) = Unit
    }

    private class ObservableToolHandle(
        override val tool: ExactComponentRef,
    ) : ToolUiHandle {
        private val current = mutableStateOf(UiStatus(0, UiReadiness.NOT_READY, null))

        fun publish(status: UiStatus) {
            current.value = status
        }

        @Composable
        override fun status(): UiStatus = current.value

        @Composable
        override fun Content() = Unit

        override fun freeze(expectedRevision: Long): ToolUiSnapshot =
            throw UnsupportedOperationException()
    }

    private class FakeServices :
        PluginStrings,
        UiStatusSink,
        PluginUiStateStore,
        PreparationController,
        BackendProviderUiDirectory,
        ToolUiDirectory,
        UserArtifactExchange {
        override val localeGeneration: Long = 0
        override fun resolveCurrent(message: PluginMessageRef): String = message.key()
        @Composable override fun text(message: PluginMessageRef): String = message.key()
        override fun publish(status: UiStatus) = Unit
        override fun read(key: String): VersionedUiValue? = null
        override fun compareAndSet(key: String, expectedVersion: Long?, value: PluginValue) =
            VersionedUiValue(0, value)
        override fun remove(key: String, expectedVersion: Long?): Boolean = false
        override fun resolve(component: ExactComponentRef, jobId: String): ResolvedPreparationJob =
            throw UnsupportedOperationException()
        override fun executeBlocking(request: PreparationRequest): PreparationResult =
            throw UnsupportedOperationException()
        override fun restoreSelected(request: PreparationRestoreRequest): PreparationRestoreResult =
            PreparationRestoreResult(ObjectSelectionState.NONE, null)
        override suspend fun selectPrepared(request: PreparationRestoreRequest): PreparationRestoreResult =
            PreparationRestoreResult(ObjectSelectionState.CANCELLED, null)
        override fun clearPreparedSelection(component: ExactComponentRef, jobId: String, selectionSlotId: String) = false
        override fun requestStop(job: PluginJobIdentity) = Unit
        override fun candidates(slotId: String): List<ProviderUiDescriptor> = emptyList()
        override fun select(slotId: String, provider: ExactComponentRef): BackendProviderUiHandle =
            throw UnsupportedOperationException()
        override fun current(slotId: String): BackendProviderUiHandle? = null
        override fun release(slotId: String) = Unit
        override fun descriptor(dependencySlotId: String): ToolUiDescriptor =
            throw UnsupportedOperationException()
        override fun selectUi(dependencySlotId: String): ToolUiHandle = throw UnsupportedOperationException()
        override fun currentUi(dependencySlotId: String): ToolUiHandle? = null
        override fun releaseUi(dependencySlotId: String) = Unit
        override fun restoreArtifact(request: ArtifactSelectionRequest) =
            ArtifactSelectionResult(ObjectSelectionState.NONE, null)
        override suspend fun selectArtifact(request: ArtifactSelectionRequest) =
            ArtifactSelectionResult(ObjectSelectionState.CANCELLED, null)
        override fun clearArtifactSelection(selectionSlotId: String) = false
        override suspend fun exportArtifact(artifact: PluginArtifactHandle, suggestedFileName: String) = false
    }
}

private fun session(kind: PluginComponentKind): PluginSessionIdentity =
    PluginSessionIdentity(UUID.randomUUID(), component(kind), 3)

private fun component(kind: PluginComponentKind): ExactComponentRef {
    val stable = StablePackageRef("ghostlock", "test-package")
    val release = PackageReleaseRef(stable, 1)
    val target = TargetVariant(PluginPlatform.UNIVERSAL, PluginArchitecture.UNIVERSAL, "jvm", "test", 0, true)
    val exactPackage = ExactPackageRef(release, target, Sha256("11".repeat(32)))
    return ExactComponentRef(exactPackage, kind.name.lowercase(), kind)
}

private fun provenance(): PluginProvenance = PluginProvenance(
    ProvenanceKind.IMPORTED,
    component(PluginComponentKind.TOOL).exactPackage(),
    java.util.Optional.empty(),
)

private fun documentHandle(): PluginDocumentHandle = object : PluginDocumentHandle {
    override fun descriptor() = PluginDocumentDescriptor(
        "ghostlock.test",
        ContractVersion(1, 0),
        "document",
        Sha256("22".repeat(32)),
        provenance(),
    )
    override fun openStream(): InputStream = InputStream.nullInputStream()
}

private fun artifactHandle(): PluginArtifactHandle = object : PluginArtifactHandle {
    override fun descriptor() = PluginArtifactDescriptor(
        "test-artifact",
        component(PluginComponentKind.TOOL).exactPackage().target(),
        "artifact",
        Sha256("33".repeat(32)),
        provenance(),
    )
    override fun openStream(): InputStream = InputStream.nullInputStream()
    override fun materializeReadOnly(): MaterializedArtifactLease = throw UnsupportedOperationException()
}
