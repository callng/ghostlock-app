package com.ghostlock.plugin.api.v2;

import java.util.List;

public record BackendRunReport(
        DomainCompletion completion,
        ExternalEffectState effect,
        List<PluginStageFact> stages,
        PublishedOutputSet outputs) {
    public BackendRunReport {
        completion = ApiValidation.nonNull(completion, "completion");
        effect = ApiValidation.nonNull(effect, "effect");
        stages = ApiValidation.list(stages, "stages");
        outputs = ApiValidation.nonNull(outputs, "outputs");
        ReportValidation.requireLegal(completion, effect);
        ApiValidation.unique(stages.stream().map(PluginStageFact::stageId).toList(), "stage ids");
    }
}
