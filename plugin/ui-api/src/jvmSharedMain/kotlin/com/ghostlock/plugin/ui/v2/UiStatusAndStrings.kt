package com.ghostlock.plugin.ui.v2

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.PluginMessageRef
import com.ghostlock.plugin.api.v2.PluginValue

fun interface UiStatusSink {
    fun publish(status: UiStatus)
}

interface PluginStrings {
    val localeGeneration: Long

    fun resolveCurrent(message: PluginMessageRef): String

    @Composable
    fun text(message: PluginMessageRef): String
}

interface PluginUiStateStore {
    fun read(key: String): VersionedUiValue?

    fun compareAndSet(key: String, expectedVersion: Long?, value: PluginValue): VersionedUiValue

    fun remove(key: String, expectedVersion: Long?): Boolean
}
