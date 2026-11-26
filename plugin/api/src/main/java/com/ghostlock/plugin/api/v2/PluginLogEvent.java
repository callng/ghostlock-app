package com.ghostlock.plugin.api.v2;

public record PluginLogEvent(
        PluginLogLevel level,
        PluginLogOrigin origin,
        String stableCode,
        String technicalDetail) {
    public PluginLogEvent {
        level = ApiValidation.nonNull(level, "level");
        origin = ApiValidation.nonNull(origin, "origin");
        stableCode = ApiValidation.stableCode(stableCode, "stableCode");
        technicalDetail = ApiValidation.technicalDetail(technicalDetail);
    }
}
