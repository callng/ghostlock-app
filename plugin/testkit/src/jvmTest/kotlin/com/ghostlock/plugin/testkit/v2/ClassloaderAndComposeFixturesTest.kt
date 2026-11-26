package com.ghostlock.plugin.testkit.v2

import com.ghostlock.plugin.ui.v2.UiReadiness
import com.ghostlock.plugin.ui.v2.UiStatus
import androidx.compose.runtime.DisposableEffect
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ClassloaderAndComposeFixturesTest {
    @Test
    fun protectedNamespacesRejectSdkAndComposeDefinitionsWithoutGenericJetbrainsBan() {
        assertEquals(
            listOf(
                "java.",
                "javax.",
                "kotlin.",
                "kotlinx.coroutines.",
                "androidx.compose.",
                "com.ghostlock.plugin.api.",
                "com.ghostlock.plugin.ui.",
            ),
            ProtectedNamespaceFixtures.protectedPrefixes(),
        )
        val classes = listOf(
            "java.lang.Injected",
            "javax.crypto.Injected",
            "kotlin.Injected",
            "kotlinx.coroutines.Injected",
            "com.ghostlock.plugin.api.v2.Injected",
            "com.ghostlock.plugin.ui.v2.Injected",
            "androidx.compose.runtime.Injected",
            "org.jetbrains.example.PluginPrivate",
        )
        assertEquals(
            classes.dropLast(1),
            ProtectedNamespaceFixtures.violations(classes),
        )
        assertFailsWith<IllegalStateException> { ProtectedNamespaceFixtures.requirePluginPrivate(classes) }
        ProtectedNamespaceFixtures.requirePluginPrivate(listOf("org.jetbrains.example.PluginPrivate"))
    }

    @Test
    fun payloadBoundariesRejectDuplicatesUiNativePathsAndHostNativeOwnership() {
        val sharedPrivateClass = "dev.ghostlock.PrivateHelper"
        val ui = PayloadDefinitionFixture(FixturePayloadSide.UI, listOf(sharedPrivateClass), emptyList())
        val runtime = PayloadDefinitionFixture(
            FixturePayloadSide.RUNTIME,
            listOf(sharedPrivateClass, "com.sun.jna.PluginBundled"),
            listOf("lib/x86_64/libbackend.so"),
        )
        ClassloaderBoundaryFixtures.requireValid(
            ui,
            runtime,
            RuntimeNativeOwnershipFixture(
                FixtureNativeOwner.PLUGIN_RUNTIME_CHILD,
                FixtureNativeOwner.PLUGIN_RUNTIME_CHILD,
            ),
        )

        assertFailsWith<IllegalArgumentException> {
            ClassloaderBoundaryFixtures.requireValid(
                PayloadDefinitionFixture(FixturePayloadSide.UI, listOf("a.A", "a.A"), emptyList()),
                runtime,
                RuntimeNativeOwnershipFixture(
                    FixtureNativeOwner.PLUGIN_RUNTIME_CHILD,
                    FixtureNativeOwner.PLUGIN_RUNTIME_CHILD,
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ClassloaderBoundaryFixtures.requireValid(
                PayloadDefinitionFixture(FixturePayloadSide.UI, listOf("a.A"), listOf("libbad.so")),
                runtime,
                RuntimeNativeOwnershipFixture(
                    FixtureNativeOwner.PLUGIN_RUNTIME_CHILD,
                    FixtureNativeOwner.PLUGIN_RUNTIME_CHILD,
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ClassloaderBoundaryFixtures.requireValid(
                ui,
                runtime,
                RuntimeNativeOwnershipFixture(FixtureNativeOwner.HOST, FixtureNativeOwner.PLUGIN_RUNTIME_CHILD),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ClassloaderBoundaryFixtures.requireValid(
                ui,
                runtime,
                RuntimeNativeOwnershipFixture(FixtureNativeOwner.PLUGIN_RUNTIME_CHILD, FixtureNativeOwner.HOST),
            )
        }
    }

    @Test
    fun observableStatusInvalidatesCompositionWithoutPolling() {
        val status = ObservableUiStatusFixture(UiStatus(0, UiReadiness.NOT_READY, null))
        var observed = UiReadiness.FAILED
        var compositions = 0
        ComposeFixtureHost().use { host ->
            host.setContent {
                observed = status.read().state
                compositions++
            }
            assertEquals(UiReadiness.NOT_READY, observed)
            val before = compositions

            status.publish(UiStatus(1, UiReadiness.READY, null))
            host.awaitIdle()

            assertEquals(UiReadiness.READY, observed)
            assertTrue(compositions > before)
        }
    }

    @Test
    fun observableStatusRejectsNonIncreasingRevision() {
        val status = ObservableUiStatusFixture(UiStatus(2, UiReadiness.READY, null))
        assertFailsWith<IllegalArgumentException> {
            status.publish(UiStatus(2, UiReadiness.BUSY, null))
        }
    }

    @Test
    fun concurrentStatusPublishCannotRegressRevision() {
        val status = ObservableUiStatusFixture(UiStatus(0, UiReadiness.NOT_READY, null))
        val start = CountDownLatch(1)
        val threads = listOf(1L, 2L).map { revision ->
            thread(start = true) {
                start.await()
                runCatching { status.publish(UiStatus(revision, UiReadiness.READY, null)) }
            }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(2, status.currentRevision())
    }

    @Test
    fun composeHostDisposesContentAndCloseIsIdempotent() {
        var disposed = false
        val host = ComposeFixtureHost()
        host.setContent {
            DisposableEffect(Unit) {
                onDispose { disposed = true }
            }
        }
        host.close()
        host.close()
        assertTrue(disposed)
        assertFailsWith<IllegalStateException> { host.setContent { } }
        assertFailsWith<IllegalStateException> { host.awaitIdle() }
    }
}
