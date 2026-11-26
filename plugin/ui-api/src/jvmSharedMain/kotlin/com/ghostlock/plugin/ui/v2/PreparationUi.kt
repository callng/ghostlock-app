package com.ghostlock.plugin.ui.v2

import com.ghostlock.plugin.api.v2.ExactComponentRef
import com.ghostlock.plugin.api.v2.PluginJobIdentity
import com.ghostlock.plugin.api.v2.PreparationResult
import com.ghostlock.plugin.api.v2.ResolvedPreparationJob

interface PreparationController {
    fun resolve(component: ExactComponentRef, jobId: String): ResolvedPreparationJob

    fun executeBlocking(request: PreparationRequest): PreparationResult

    fun restoreSelected(request: PreparationRestoreRequest): PreparationRestoreResult

    suspend fun selectPrepared(request: PreparationRestoreRequest): PreparationRestoreResult

    fun clearPreparedSelection(
        component: ExactComponentRef,
        jobId: String,
        selectionSlotId: String,
    ): Boolean

    fun requestStop(job: PluginJobIdentity)
}
