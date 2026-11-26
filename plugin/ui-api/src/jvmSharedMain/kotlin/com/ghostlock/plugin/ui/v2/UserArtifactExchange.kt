package com.ghostlock.plugin.ui.v2

import com.ghostlock.plugin.api.v2.*

interface ScriptArtifactStore {
    fun importArtifact(
        languageId: String,
        source: PluginArtifactHandle,
        webBundle: VerifiedWebBundleRef?,
    ): ScriptArtifact

    fun create(
        languageId: String,
        utf8Source: ByteArray,
        webBundle: VerifiedWebBundleRef?,
    ): ScriptArtifact
}

interface UserArtifactExchange {
    fun restoreArtifact(request: ArtifactSelectionRequest): ArtifactSelectionResult

    suspend fun selectArtifact(request: ArtifactSelectionRequest): ArtifactSelectionResult

    fun clearArtifactSelection(selectionSlotId: String): Boolean

    suspend fun exportArtifact(
        artifact: PluginArtifactHandle,
        suggestedFileName: String,
    ): Boolean
}
