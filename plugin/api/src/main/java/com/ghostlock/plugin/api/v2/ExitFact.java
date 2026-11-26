package com.ghostlock.plugin.api.v2;

public record ExitFact(ExitFactKind kind, long value) {
    public ExitFact {
        kind = ApiValidation.nonNull(kind, "kind");
    }
}
