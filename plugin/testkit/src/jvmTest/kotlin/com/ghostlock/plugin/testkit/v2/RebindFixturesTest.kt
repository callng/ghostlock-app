package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.api.v2.ExactComponentRef
import com.ghostlock.plugin.api.v2.ExactPackageRef
import com.ghostlock.plugin.api.v2.PackageReleaseRef
import com.ghostlock.plugin.api.v2.PluginArchitecture
import com.ghostlock.plugin.api.v2.PluginComponentKind
import com.ghostlock.plugin.api.v2.PluginException
import com.ghostlock.plugin.api.v2.PluginPlatform
import com.ghostlock.plugin.api.v2.Sha256
import com.ghostlock.plugin.api.v2.StableComponentRef
import com.ghostlock.plugin.api.v2.StablePackageRef
import com.ghostlock.plugin.api.v2.TargetVariant
import com.ghostlock.plugin.ui.v2.ObjectSelectionState
import com.ghostlock.plugin.ui.v2.PreparationRestoreRequest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RebindFixturesTest {
    @Test
    fun repeatedRestoreReturnsFreshHandlesWithinCallerScope() {
        val store = RebindFixtureStore()
        val caller = caller("provider-a")
        val component = component("11")
        val inputs = mapOf("source" to Sha256("22".repeat(32)))
        val parameters = mapOf("config" to Sha256("33".repeat(32)))
        store.publishSelected(
            caller, component, "extract", "profile", inputs, parameters, mapOf("profile" to byteArrayOf(1)),
        )
        val request = request(component, inputs, parameters)

        val first = store.restore(caller, request)
        val second = store.restore(caller, request)

        assertEquals(ObjectSelectionState.RESTORED, first.state)
        assertEquals(ObjectSelectionState.RESTORED, second.state)
        val firstHandle = first.outputs!!.documents()["profile"] as FixtureDocumentHandle
        val secondHandle = second.outputs!!.documents()["profile"] as FixtureDocumentHandle
        assertNotEquals(firstHandle.leaseId, secondHandle.leaseId)
        assertEquals(1, store.selectedRootCount())
    }

    @Test
    fun callerContextsCannotRestoreReplaceStaleOrClearEachOthersSelection() {
        val store = RebindFixtureStore()
        val callerA = caller("provider-a")
        val callerB = caller("provider-b")
        val exact = component("11")
        val changed = component("44")
        store.publishSelected(
            callerA, exact, "extract", "profile", emptyMap(), emptyMap(), mapOf("profile" to byteArrayOf(1)),
        )
        assertEquals(ObjectSelectionState.NONE, store.restore(callerB, request(exact, emptyMap(), emptyMap())).state)

        store.publishSelected(
            callerB, exact, "extract", "profile", emptyMap(), emptyMap(), mapOf("profile" to byteArrayOf(2)),
        )
        assertEquals(2, store.selectedRootCount())
        assertEquals(ObjectSelectionState.STALE, store.restore(callerB, request(changed, emptyMap(), emptyMap())).state)
        assertEquals(1, store.selectedRootCount())
        assertEquals(ObjectSelectionState.RESTORED, store.restore(callerA, request(exact, emptyMap(), emptyMap())).state)
        assertFalse(store.clear(callerB, exact, "extract", "profile"))
        assertTrue(store.clear(callerA, exact, "extract", "profile"))
    }

    @Test
    fun staleMissingAndClearReleaseSelectionRootsWithoutClaimingPhysicalDeletion() {
        val store = RebindFixtureStore()
        val caller = caller("provider")
        val exact = component("11")
        val changed = component("44")
        val staleRecord = store.publishSelected(
            caller, exact, "extract", "profile", emptyMap(), emptyMap(), mapOf("profile" to byteArrayOf(1)),
        )
        assertEquals(ObjectSelectionState.STALE, store.restore(caller, request(changed, emptyMap(), emptyMap())).state)
        assertTrue(staleRecord in store.recordIds())
        assertTrue(staleRecord in store.eligibleForCollection())

        val missingRecord = store.publishSelected(
            caller, exact, "extract", "profile", emptyMap(), emptyMap(), mapOf("profile" to byteArrayOf(2)),
        )
        store.markMissing(missingRecord)
        assertEquals(ObjectSelectionState.MISSING, store.restore(caller, request(exact, emptyMap(), emptyMap())).state)
        assertTrue(missingRecord in store.recordIds())

        val rootedRecord = store.publishSelected(
            caller, exact, "extract", "profile", emptyMap(), emptyMap(), mapOf("profile" to byteArrayOf(3)),
        )
        store.retainRecord(rootedRecord)
        assertTrue(store.clear(caller, exact, "extract", "profile"))
        assertFalse(rootedRecord in store.eligibleForCollection())
        store.releaseRecord(rootedRecord)
        assertTrue(rootedRecord in store.eligibleForCollection())
        val collected = store.collectUnrooted()
        assertTrue(setOf(staleRecord, missingRecord, rootedRecord).all(collected::contains))
    }

    @Test
    fun partialCancelledAndCommitFailedPublicationPreserveOldSelection() {
        val store = RebindFixtureStore()
        val caller = caller("provider")
        val component = component("11")
        store.publishSelected(
            caller, component, "extract", "profile", emptyMap(), emptyMap(), mapOf("profile" to byteArrayOf(9)),
        )

        val partial = store.beginPublication(
            caller, component, "extract", "profile", emptyMap(), emptyMap(), setOf("profile", "metadata"),
        )
        partial.stageDocument("profile", byteArrayOf(1))
        assertFailsWith<PluginException> { partial.publish() }
        assertEquals(FixturePublicationState.FAILED, partial.state)
        assertContentEquals(byteArrayOf(9), restoredBytes(store, caller, component, "profile"))

        val cancelled = store.beginPublication(
            caller, component, "extract", "profile", emptyMap(), emptyMap(), setOf("profile"),
        )
        cancelled.stageDocument("profile", byteArrayOf(2))
        cancelled.cancel()
        assertEquals(FixturePublicationState.CANCELLED, cancelled.state)
        assertFailsWith<PluginException> { cancelled.publish() }
        assertContentEquals(byteArrayOf(9), restoredBytes(store, caller, component, "profile"))

        val commitFailed = store.beginPublication(
            caller, component, "extract", "profile", emptyMap(), emptyMap(), setOf("profile", "metadata"),
        )
        commitFailed.stageDocument("profile", byteArrayOf(3))
        commitFailed.stageDocument("metadata", byteArrayOf(4))
        val recordsBeforeFailure = store.recordIds()
        val rootsBeforeFailure = store.selectedRootCount()
        assertFailsWith<PluginException> { commitFailed.publish(simulateCommitFailure = true) }
        assertEquals(FixturePublicationState.FAILED, commitFailed.state)
        assertEquals(recordsBeforeFailure, store.recordIds())
        assertEquals(rootsBeforeFailure, store.selectedRootCount())
        assertContentEquals(byteArrayOf(9), restoredBytes(store, caller, component, "profile"))
    }

    @Test
    fun multiOutputPublicationCommitsAsOneSelectionAndLeavesOldRecordCollectible() {
        val store = RebindFixtureStore()
        val caller = caller("provider")
        val component = component("11")
        val old = store.publishSelected(
            caller, component, "extract", "profile", emptyMap(), emptyMap(), mapOf("profile" to byteArrayOf(1)),
        )
        val batch = store.beginPublication(
            caller, component, "extract", "profile", emptyMap(), emptyMap(), setOf("profile", "metadata"),
        )
        batch.stageDocument("profile", byteArrayOf(2))
        batch.stageDocument("metadata", byteArrayOf(3))
        val current = batch.publish()

        val restored = store.restore(caller, request(component, emptyMap(), emptyMap()))
        assertEquals(setOf("profile", "metadata"), restored.outputs!!.documents().keys)
        assertEquals(setOf(old), store.eligibleForCollection())
        assertTrue(current in store.recordIds())
    }

    @Test
    fun partialCutoffRebindExpiresNewLeasesAndRetainsUiSelection() {
        val store = RebindFixtureStore()
        val caller = caller("provider")
        val component = component("11")
        store.publishSelected(
            caller,
            component,
            "extract",
            "profile",
            emptyMap(),
            emptyMap(),
            linkedMapOf("profile" to byteArrayOf(1), "metadata" to byteArrayOf(2)),
        )
        val existingUiHandle = store.restore(caller, request(component, emptyMap(), emptyMap()))
            .outputs!!.documents()["profile"] as FixtureDocumentHandle

        val failed = store.rebindForCutoff(
            caller,
            request(component, emptyMap(), emptyMap()),
            failAfterAcquisitions = 1,
        )
        assertEquals(FixtureCutoffRebindState.FAILED, failed.state)
        assertTrue(failed.rolledBackHandles.isNotEmpty())
        assertTrue(failed.rolledBackHandles.none { it.isActive })
        assertTrue(existingUiHandle.isActive)
        assertEquals(1, store.selectedRootCount())
        assertEquals(ObjectSelectionState.RESTORED, store.restore(caller, request(component, emptyMap(), emptyMap())).state)

        store.rebindForCutoff(caller, request(component, emptyMap(), emptyMap())).use { bound ->
            assertEquals(FixtureCutoffRebindState.BOUND, bound.state)
            assertTrue(bound.handles.all { it.isActive })
        }
    }

    private fun restoredBytes(
        store: RebindFixtureStore,
        caller: FixtureCallerContext,
        component: ExactComponentRef,
        outputId: String,
    ): ByteArray = store.restore(caller, request(component, emptyMap(), emptyMap()))
        .outputs!!.documents()[outputId]!!.openStream().use { it.readBytes() }

    private fun request(
        component: ExactComponentRef,
        inputs: Map<String, Sha256>,
        parameters: Map<String, Sha256>,
    ) = PreparationRestoreRequest(component, "extract", "profile", inputs, parameters)

    private fun caller(componentId: String): FixtureCallerContext = FixtureCallerContext(
        StableComponentRef(StablePackageRef("dev.ghostlock", "backend"), componentId),
    )

    private fun component(rootByte: String): ExactComponentRef {
        val stable = StablePackageRef("dev.ghostlock", "testkit")
        val release = PackageReleaseRef(stable, 1)
        val target = TargetVariant(
            PluginPlatform.ANDROID,
            PluginArchitecture.ARM64,
            "arm64-v8a",
            "android-arm64",
            31,
            false,
        )
        return ExactComponentRef(
            ExactPackageRef(release, target, Sha256(rootByte.repeat(32))),
            "extractor",
            PluginComponentKind.TOOL,
        )
    }
}
