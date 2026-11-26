package com.ghostlock.plugin.api.v2;

import java.util.Optional;

public record PluginStageFact(
        String stageId,
        StageState state,
        String reasonCode,
        Optional<PluginMessageRef> message,
        Optional<ExitFact> exitFact) {
    public PluginStageFact {
        stageId = ApiValidation.stableCode(stageId, "stageId");
        state = ApiValidation.nonNull(state, "state");
        reasonCode = ApiValidation.stableCode(reasonCode, "reasonCode");
        message = ApiValidation.optional(message, "message");
        exitFact = ApiValidation.optional(exitFact, "exitFact");
    }
}
