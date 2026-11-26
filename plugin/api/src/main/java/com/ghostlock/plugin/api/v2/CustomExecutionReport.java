package com.ghostlock.plugin.api.v2;

import java.util.List;

public record CustomExecutionReport(
        DomainCompletion completion,
        ExternalEffectState effect,
        PluginValue result,
        List<PluginStageFact> stages) {
    public CustomExecutionReport {
        completion = ApiValidation.nonNull(completion, "completion");
        effect = ApiValidation.nonNull(effect, "effect");
        result = ApiValidation.nonNull(result, "result");
        stages = ApiValidation.list(stages, "stages");
        ReportValidation.requireLegal(completion, effect);
        ApiValidation.unique(stages.stream().map(PluginStageFact::stageId).toList(), "stage ids");
    }
}
